// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.optics.util;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.IntStream;
import org.higherkindedj.hkt.Applicative;
import org.higherkindedj.hkt.Kind;
import org.higherkindedj.hkt.Monoid;
import org.higherkindedj.hkt.TypeArity;
import org.higherkindedj.hkt.WitnessArity;
import org.higherkindedj.optics.Fold;
import org.higherkindedj.optics.Lens;
import org.higherkindedj.optics.Traversal;
import org.jspecify.annotations.NullMarked;

/**
 * A final utility class providing static factory methods for optics over trees: structures whose
 * parts have the same type as the whole.
 *
 * <p>A tree reaches a program in one of three shapes, and each has its own factory:
 *
 * <ul>
 *   <li>{@link #nested(Lens)}: the children are a component of the node, as in a record with a
 *       {@code List<Self>} field. A {@link Traversal} over every node.
 *   <li>{@link #rows(Function, Function)}: the nodes are a flat list and each names its parent, as
 *       in rows read from a table with a parent id column. A {@link Traversal} over every row, in
 *       depth-first order.
 *   <li>{@link #reachable(Function, Function)}: the children are found by a lookup that the node
 *       does not hold, as in a registry or a query. A read-only {@link Fold} over every node the
 *       lookup reaches.
 * </ul>
 *
 * <p>The third is a {@code Fold} and not a {@code Traversal} because a lookup can read a node's
 * children and has nowhere to write them back.
 *
 * <p>{@link #transform(Lens, Function, Object)} is not an optic. It rewrites a nested tree from the
 * leaves up, for the rewrite in which a parent must see its rewritten children.
 *
 * <p>Each walk throws a {@code NullPointerException} when it meets a null child or row.
 *
 * <p>Example usage:
 *
 * <pre>{@code
 * record Category(String name, List<Category> children) {}
 *
 * Lens<Category, List<Category>> children =
 *     Lens.of(Category::children, (category, kids) -> new Category(category.name(), kids));
 * Lens<Category, String> name =
 *     Lens.of(Category::name, (category, n) -> new Category(n, category.children()));
 *
 * Traversal<Category, String> everyName = TreeTraversals.nested(children).andThen(name);
 *
 * List<String> names = Traversals.getAll(everyName, root);           // parents before children
 * Category shouted = Traversals.modify(everyName, String::toUpperCase, root);
 * }</pre>
 */
@NullMarked
public final class TreeTraversals {

  /** Private constructor to prevent instantiation. */
  private TreeTraversals() {}

  /**
   * Creates a {@code Traversal} that focuses on every node of a tree whose children are a component
   * of the node: the node it is given, then each child and that child's descendants, parents before
   * children and siblings in list order.
   *
   * <p>The function passed to {@code modifyF} is given each node as the source holds it, and what
   * it returns supplies the node's own data. The children of the rebuilt node are always the
   * traversed children of the original, so a function that adds, removes or reorders children has
   * that part of its answer replaced. To change one node's children, modify through the {@code
   * children} lens; to reshape every level, use {@link #transform(Lens, Function, Object)}.
   *
   * <p>The traversal laws hold for functions that neither change a node's children nor read them to
   * decide its other components. Composing with a lens onto another component, as in {@code
   * nested(children).andThen(name)}, gives a traversal for which the laws hold for every function.
   *
   * <p>The nodes must form a tree. Nothing here guards against children that lead back to an
   * ancestor, and on such input the walk does not finish: it lists nodes until memory runs out. A
   * record whose children list can still change can be added to that list; one that copies the list
   * with {@code List.copyOf} cannot.
   *
   * <p>The walk keeps its own stack, so a deep tree cannot overflow the thread's. The effects are
   * combined as {@link Traversals#forList()} combines those of a list of the same nodes, so an
   * applicative that is stack-safe over a long list is stack-safe here. The children of each
   * rebuilt node are an unmodifiable list.
   *
   * @param children A lens onto a node's immediate children, none of them null: an empty list,
   *     never null, for a node with none.
   * @param <A> The node type.
   * @return A {@code Traversal} over a node and all of its descendants.
   * @throws NullPointerException if {@code children} is null.
   */
  public static <A> Traversal<A, A> nested(final Lens<A, List<A>> children) {
    Objects.requireNonNull(children, "children must not be null");
    final Traversal<List<A>, A> inOrder = Traversals.forList();
    return new Traversal<>() {
      @Override
      public <F extends WitnessArity<TypeArity.Unary>> Kind<F, A> modifyF(
          final Function<A, Kind<F, A>> f, final A source, final Applicative<F> applicative) {
        final List<A> parentsFirst = new ArrayList<>();
        final List<Integer> childCounts = new ArrayList<>();
        collect(source, children, parentsFirst, childCounts);
        return applicative.map(
            modified -> rebuild(modified, childCounts, children, Function.identity()),
            inOrder.modifyF(f, parentsFirst, applicative));
      }
    };
  }

  /**
   * Rewrites a nested tree from the leaves up: each node's children are rewritten first, and {@code
   * f} is then given the node holding its rewritten children.
   *
   * <p>This is the rewrite {@link #nested(Lens)} cannot do. There the function sees each node as
   * the source holds it, and whatever it does to the children is replaced. Here the function sees
   * the children as already rewritten, and the node it returns is the one its parent receives,
   * children included. Use it where a node's new value depends on its children's new values: a
   * total worked out from the totals below it, or an expression simplified once its operands are.
   *
   * <p>{@code f} is called once for each node, after every one of that node's descendants. The
   * order among nodes that are not ancestor and descendant is not specified. Before {@code f} sees
   * a node, its children are an unmodifiable list.
   *
   * <p>The nodes must form a tree, as for {@code nested}. The walk keeps its own stack, so a deep
   * tree cannot overflow the thread's.
   *
   * <p>Example:
   *
   * <pre>{@code
   * record Folder(String name, long size, List<Folder> children) {}
   *
   * // each folder's size becomes its own plus the totals of the folders in it
   * Folder totalled =
   *     TreeTraversals.transform(
   *         children,
   *         folder ->
   *             new Folder(
   *                 folder.name(),
   *                 folder.size() + folder.children().stream().mapToLong(Folder::size).sum(),
   *                 folder.children()),
   *         root);
   * }</pre>
   *
   * @param children A lens onto a node's immediate children, none of them null: an empty list,
   *     never null, for a node with none.
   * @param f Rewrites a node whose children have been rewritten, never to null.
   * @param root The root of the tree to rewrite.
   * @param <A> The node type.
   * @return The rewritten root.
   * @throws NullPointerException if {@code children} or {@code f} is null.
   */
  public static <A> A transform(
      final Lens<A, List<A>> children, final Function<? super A, ? extends A> f, final A root) {
    Objects.requireNonNull(children, "children must not be null");
    Objects.requireNonNull(f, "f must not be null");
    final List<A> parentsFirst = new ArrayList<>();
    final List<Integer> childCounts = new ArrayList<>();
    collect(root, children, parentsFirst, childCounts);
    return rebuild(
        parentsFirst,
        childCounts,
        children,
        node -> Objects.requireNonNull(f.apply(node), "f must not return null"));
  }

  /**
   * Lists the nodes of a tree parents first, and beside each the number of children it has, which
   * is what {@link #rebuild} needs to put the tree back together.
   */
  private static <A> void collect(
      final A source,
      final Lens<A, List<A>> children,
      final List<A> parentsFirst,
      final List<Integer> childCounts) {
    final Deque<A> pending = new ArrayDeque<>();
    pending.push(source);
    while (!pending.isEmpty()) {
      final A node = pending.pop();
      final List<A> kids =
          Objects.requireNonNull(children.get(node), "children must not return null");
      parentsFirst.add(node);
      childCounts.add(kids.size());
      for (final A kid : kids.reversed()) {
        pending.push(Objects.requireNonNull(kid, "children must not contain null"));
      }
    }
  }

  /**
   * Reassembles a tree from its nodes listed parents first and the number of children each had.
   * Working from the last node back, the children of a node are the subtrees most recently built.
   * Each node is passed through {@code rebuilt} as it is built, and what that returns is what its
   * parent receives.
   */
  private static <A> A rebuild(
      final List<A> parentsFirst,
      final List<Integer> childCounts,
      final Lens<A, List<A>> children,
      final Function<? super A, ? extends A> rebuilt) {
    final Deque<A> built = new ArrayDeque<>();
    for (int index = parentsFirst.size() - 1; index >= 0; index--) {
      final int count = childCounts.get(index);
      final List<A> kids = new ArrayList<>(count);
      for (int child = 0; child < count; child++) {
        kids.add(built.pop());
      }
      built.push(
          rebuilt.apply(children.set(Collections.unmodifiableList(kids), parentsFirst.get(index))));
    }
    return built.pop();
  }

  /**
   * Creates a {@code Traversal} that focuses on every row of a flat list in which each row names
   * its parent, visiting the rows depth-first: a parent before its children unless parent keys form
   * a cycle, and both roots and siblings in the order the list holds them.
   *
   * <p>A row starts a tree when {@code parentKey} gives it no parent, or names a parent that is not
   * in the list. The second case is what makes a loaded subtree work: its top row still names the
   * parent it has in the table, and is treated as a root here.
   *
   * <p>Every row is focused exactly once, whatever keys and parent keys the rows hold, and a null
   * row throws a {@code NullPointerException} before any is focused. Rows that no root reaches,
   * which happens when parent keys form a cycle, are visited after the trees, in list order, each
   * followed by those of its descendants not yet visited, so among them a row can come before its
   * parent. When two rows share a key, the first to be visited is followed by the rows naming that
   * key as their parent.
   *
   * <p>Each row is written back to the position it was read from, so the rebuilt list has the
   * source's order and size, and is unmodifiable. For a pure {@code modify} the result is therefore
   * the one {@link Traversals#forList()} gives; the depth-first order shows in {@code getAll}, in
   * the order effects run, and in combinators that depend on order such as {@link
   * Traversals#partsOf(Traversal)}.
   *
   * <p>The order is worked out from the rows as they are read, so a function that changes a row's
   * key or its parent's changes the order of the next walk. The traversal laws hold for functions
   * that leave both alone. Composing with a lens onto another component, as in {@code rows(key,
   * parentKey).andThen(label)}, gives a traversal for which the laws hold for every function.
   *
   * <p>The walk keeps its own stack, so a deep tree cannot overflow the thread's. The effects are
   * combined as {@link Traversals#forList()} combines those of the list.
   *
   * <p>Example:
   *
   * <pre>{@code
   * record Row(String id, Optional<String> parentId, String label) {}
   *
   * Traversal<List<Row>, Row> depthFirst = TreeTraversals.rows(Row::id, Row::parentId);
   *
   * List<Row> listing = Traversals.getAll(depthFirst, rows);   // each parent, then its children
   *
   * // where the parent id is a nullable component and not an Optional
   * record RawRow(String id, @Nullable String parentId) {}
   *
   * TreeTraversals.rows(RawRow::id, row -> Optional.ofNullable(row.parentId()));
   * }</pre>
   *
   * @param key Gives the key that identifies a row, never null.
   * @param parentKey Gives the key of a row's parent, or empty, never null, for a row that has
   *     none.
   * @param <K> The key type, compared with {@code equals} and {@code hashCode}. Both functions give
   *     this one type, so that a parent's key can equal a row's. The compiler holds two method
   *     references to that, but widens it for a lambda whose body is a generic call such as {@code
   *     Optional.ofNullable}; writing the types, as in {@code TreeTraversals.<String,
   *     Row>rows(...)}, holds a lambda to it too.
   * @param <A> The row type.
   * @return A {@code Traversal} over the rows of a list, in depth-first order.
   * @throws NullPointerException if {@code key} or {@code parentKey} is null.
   */
  public static <K, A> Traversal<List<A>, A> rows(
      final Function<? super A, ? extends K> key,
      final Function<? super A, ? extends Optional<K>> parentKey) {
    Objects.requireNonNull(key, "key must not be null");
    Objects.requireNonNull(parentKey, "parentKey must not be null");
    final Traversal<List<A>, A> inOrder = Traversals.forList();
    return new Traversal<>() {
      @Override
      public <F extends WitnessArity<TypeArity.Unary>> Kind<F, List<A>> modifyF(
          final Function<A, Kind<F, A>> f, final List<A> source, final Applicative<F> applicative) {
        final List<A> rows = new ArrayList<>(source);
        final int[] order = depthFirstOrder(rows, key, parentKey);
        final int[] visitOf = new int[order.length];
        for (int visit = 0; visit < order.length; visit++) {
          visitOf[order[visit]] = visit;
        }
        final List<A> depthFirst = Arrays.stream(order).mapToObj(rows::get).toList();
        return applicative.map(
            modified ->
                IntStream.range(0, visitOf.length)
                    .mapToObj(position -> modified.get(visitOf[position]))
                    .toList(),
            inOrder.modifyF(f, depthFirst, applicative));
      }
    };
  }

  /**
   * Creates a read-only {@code Fold} that focuses on a node and every node reachable from it
   * through a lookup of children, with no limit on depth. Equivalent to {@link #reachable(Function,
   * Function, int)} with a depth of {@link Integer#MAX_VALUE}; see it for an example and the rules
   * a walk follows.
   *
   * @param key Gives the key that identifies a node, never null.
   * @param children Looks up a node's immediate children, none of them null: empty, never null, for
   *     a node with none.
   * @param <K> The key type, compared with {@code equals} and {@code hashCode}.
   * @param <A> The node type.
   * @return A {@code Fold} over the start node and every node reachable from it.
   * @throws NullPointerException if {@code key} or {@code children} is null.
   */
  public static <K, A> Fold<A, A> reachable(
      final Function<? super A, ? extends K> key,
      final Function<? super A, ? extends Iterable<? extends A>> children) {
    return reachable(key, children, Integer.MAX_VALUE);
  }

  /**
   * Creates a read-only {@code Fold} that focuses on a node and every node reachable from it
   * through a lookup of children, with no limit on depth, where each node is its own key.
   * Equivalent to {@link #reachable(Function, Function)} with {@code Function.identity()} for the
   * key: see it for the rules a walk follows.
   *
   * <p>A node's {@code equals} and {@code hashCode} decide what counts as visited, so a node
   * reached twice is visited once. Where a record used as its own key holds a list, comparing it
   * compares that list in full each time the node is met; pass a key function instead when that
   * cost matters.
   *
   * @param children Looks up a node's immediate children, none of them null: empty, never null, for
   *     a node with none.
   * @param <A> The node type, which is also its key.
   * @return A {@code Fold} over the start node and every node reachable from it.
   * @throws NullPointerException if {@code children} is null.
   */
  public static <A> Fold<A, A> reachable(
      final Function<? super A, ? extends Iterable<? extends A>> children) {
    return reachable(Function.identity(), children);
  }

  /**
   * Creates a read-only {@code Fold} that focuses on a node and every node reachable from it
   * through a lookup of children, no more than {@code maxDepth} steps away, where each node is its
   * own key. Equivalent to {@link #reachable(Function, Function, int)} with {@code
   * Function.identity()} for the key: see it for the rules a walk follows.
   *
   * <p>A node's {@code equals} and {@code hashCode} decide what counts as visited, so a node
   * reached twice is visited once. Where a record used as its own key holds a list, comparing it
   * compares that list in full each time the node is met; pass a key function instead when that
   * cost matters.
   *
   * @param children Looks up a node's immediate children, none of them null: empty, never null, for
   *     a node with none.
   * @param maxDepth The greatest number of steps from the start node at which a node is visited.
   * @param <A> The node type, which is also its key.
   * @return A {@code Fold} over the start node and the nodes reachable from it within the limit.
   * @throws NullPointerException if {@code children} is null.
   * @throws IllegalArgumentException if {@code maxDepth} is negative.
   */
  public static <A> Fold<A, A> reachable(
      final Function<? super A, ? extends Iterable<? extends A>> children, final int maxDepth) {
    return reachable(Function.identity(), children, maxDepth);
  }

  /**
   * Creates a read-only {@code Fold} that focuses on a node and every node reachable from it
   * through a lookup of children, no more than {@code maxDepth} steps away: the start node, then
   * each child and that child's descendants, parents before children and siblings in the order the
   * lookup returns them.
   *
   * <p>Each key is visited once. A node whose key has already been visited is skipped along with
   * its children, so a lookup that loops back on itself ends the walk there, and a node that two
   * parents share is visited under the first.
   *
   * <p>The start node is at depth zero. A node at {@code maxDepth} is visited and its children are
   * not looked up. Depth is counted along the path the walk takes, so when a node can be reached by
   * two paths of different length it is the first path, in depth-first order, that decides whether
   * the node's children are within the limit.
   *
   * <p>The lookup is called once for each node visited short of the depth limit, and only when the
   * fold is run. A search such as {@code find} or {@code exists} stops the walk, and the lookups,
   * at its answer. Each result is read as the walk goes, so it must not change, nor be reused by a
   * later lookup, until the fold finishes. The walk keeps its own stack, so a deep chain cannot
   * overflow the thread's.
   *
   * <p>The fold does not report a key it skipped or a limit it reached. The lookup may lead
   * anywhere, not only to children: one that gives a type's supertype walks an inheritance chain
   * upwards.
   *
   * <p>Example:
   *
   * <pre>{@code
   * // a node that holds no children; childrenOf(id) stands for the query that finds them
   * record Folder(String id, boolean hidden) {}
   *
   * Fold<Folder, Folder> subtree =
   *     TreeTraversals.reachable(Folder::id, folder -> childrenOf(folder.id()), 5);
   *
   * List<Folder> found = subtree.getAll(root);       // the root, then its descendants to depth 5
   * boolean anyHidden = subtree.exists(Folder::hidden, root);
   * }</pre>
   *
   * @param key Gives the key that identifies a node, never null.
   * @param children Looks up a node's immediate children, none of them null: empty, never null, for
   *     a node with none.
   * @param maxDepth The greatest number of steps from the start node at which a node is visited.
   * @param <K> The key type, compared with {@code equals} and {@code hashCode}.
   * @param <A> The node type.
   * @return A {@code Fold} over the start node and the nodes reachable from it within the limit.
   * @throws NullPointerException if {@code key} or {@code children} is null.
   * @throws IllegalArgumentException if {@code maxDepth} is negative.
   */
  public static <K, A> Fold<A, A> reachable(
      final Function<? super A, ? extends K> key,
      final Function<? super A, ? extends Iterable<? extends A>> children,
      final int maxDepth) {
    Objects.requireNonNull(key, "key must not be null");
    Objects.requireNonNull(children, "children must not be null");
    if (maxDepth < 0) {
      throw new IllegalArgumentException("maxDepth must not be negative: " + maxDepth);
    }
    return new Fold<>() {
      @Override
      public <M> M foldMap(
          final Monoid<M> monoid, final Function<? super A, ? extends M> f, final A source) {
        final Set<K> visited = new HashSet<>();
        final Deque<Iterator<? extends A>> path = new ArrayDeque<>();
        path.push(List.of(source).iterator());
        M result = monoid.empty();
        while (!path.isEmpty()) {
          final Iterator<? extends A> siblings = path.peek();
          if (!siblings.hasNext()) {
            path.pop();
          } else {
            final A node =
                Objects.requireNonNull(siblings.next(), "children must not contain null");
            if (visited.add(Objects.requireNonNull(key.apply(node), "key must not return null"))) {
              result = monoid.combine(result, f.apply(node));
              if (path.size() <= maxDepth) {
                path.push(
                    Objects.requireNonNull(children.apply(node), "children must not return null")
                        .iterator());
              }
            }
          }
        }
        return result;
      }
    };
  }

  /**
   * Orders the positions of a list of rows depth-first: each root and its descendants in turn, then
   * whatever no root reaches. Every position appears exactly once.
   */
  private static <K, A> int[] depthFirstOrder(
      final List<A> rows,
      final Function<? super A, ? extends K> key,
      final Function<? super A, ? extends Optional<K>> parentKey) {
    final int size = rows.size();
    final List<K> keys = new ArrayList<>(size);
    for (final A row : rows) {
      Objects.requireNonNull(row, "rows must not contain null");
      keys.add(Objects.requireNonNull(key.apply(row), "key must not return null"));
    }
    final Set<K> present = new HashSet<>(keys);
    final Map<K, List<Integer>> childrenOf = new HashMap<>();
    final List<Integer> starts = new ArrayList<>(size);
    for (int position = 0; position < size; position++) {
      final int child = position;
      Objects.requireNonNull(parentKey.apply(rows.get(position)), "parentKey must not return null")
          .filter(present::contains)
          .ifPresentOrElse(
              parent -> childrenOf.computeIfAbsent(parent, _ -> new ArrayList<>()).add(child),
              () -> starts.add(child));
    }
    for (int position = 0; position < size; position++) {
      starts.add(position);
    }

    final int[] order = new int[size];
    final boolean[] visited = new boolean[size];
    final Deque<Integer> pending = new ArrayDeque<>();
    int count = 0;
    for (final int start : starts) {
      pending.push(start);
      while (!pending.isEmpty()) {
        final int position = pending.pop();
        if (!visited[position]) {
          visited[position] = true;
          order[count++] = position;
          final List<Integer> children = childrenOf.remove(keys.get(position));
          if (children != null) {
            for (final Integer child : children.reversed()) {
              pending.push(child);
            }
          }
        }
      }
    }
    return order;
  }
}
