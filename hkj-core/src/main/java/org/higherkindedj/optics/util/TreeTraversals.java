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
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.UnaryOperator;
import org.higherkindedj.hkt.Applicative;
import org.higherkindedj.hkt.Kind;
import org.higherkindedj.hkt.Monad;
import org.higherkindedj.hkt.Monoid;
import org.higherkindedj.hkt.Monoids;
import org.higherkindedj.hkt.TypeArity;
import org.higherkindedj.hkt.WitnessArity;
import org.higherkindedj.hkt.list.ListKindHelper;
import org.higherkindedj.hkt.list.ListTraverse;
import org.higherkindedj.optics.Fold;
import org.higherkindedj.optics.Lens;
import org.higherkindedj.optics.Traversal;
import org.higherkindedj.optics.indexed.IndexedFold;
import org.higherkindedj.optics.indexed.IndexedTraversal;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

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
 * <p>Each factory has an indexed form, {@link #nestedIndexed(Lens)}, {@link #rowsIndexed(Function,
 * Function)} and {@link #reachableIndexed(Function, Function)}, which walks in the same order and
 * gives the function each node's {@link Trail} beside the node: its depth and its ancestors.
 *
 * <p>{@link #transform(Lens, Function, Object)} is not an optic. It rewrites a nested tree from the
 * leaves up, for the rewrite in which a parent must see its rewritten children. {@link
 * #transformM(Lens, Function, Object, Monad)} is the same rewrite where each node's new value is an
 * effect, and {@link #rewrite(Lens, Function, Object)} applies a rule from the leaves up until it
 * gives empty at every node. Neither of these is an optic either.
 *
 * <p>Each walk throws a {@code NullPointerException} when it meets a null child or row, and when a
 * function that rewrites a node returns null.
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

  /** Marks a row the walk started from, rather than reached from its parent. */
  private static final int NO_PARENT = -1;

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
        collect(source, children, List::reversed, parentsFirst, childCounts);
        return applicative.map(
            modified -> rebuild(modified, childCounts, children, Function.identity()),
            inOrder.modifyF(f, parentsFirst, applicative));
      }
    };
  }

  /**
   * Creates an {@code IndexedTraversal} that focuses on every node of a tree, as {@link
   * #nested(Lens)} does, with each node's {@link Trail} as its index: the node's depth, and its
   * ancestors as the source holds them.
   *
   * <p>With the index dropped, this is {@code nested(children)}: see it for the order, the laws and
   * what the walk asks of the tree.
   *
   * <p>Example:
   *
   * <pre>{@code
   * // a listing with each name indented by its depth
   * IndexedTraversals.toIndexedList(TreeTraversals.nestedIndexed(children), root)
   *     .forEach(
   *         found ->
   *             System.out.println("  ".repeat(found.first().depth()) + found.second().name()));
   * }</pre>
   *
   * @param children A lens onto a node's immediate children, none of them null: an empty list,
   *     never null, for a node with none.
   * @param <A> The node type.
   * @return An {@code IndexedTraversal} over a node and all of its descendants, each with its
   *     trail.
   * @throws NullPointerException if {@code children} is null.
   */
  public static <A> IndexedTraversal<Trail<A>, A, A> nestedIndexed(
      final Lens<A, List<A>> children) {
    Objects.requireNonNull(children, "children must not be null");
    return new IndexedTraversal<>() {
      @Override
      public <F extends WitnessArity<TypeArity.Unary>> Kind<F, A> imodifyF(
          final BiFunction<Trail<A>, A, Kind<F, A>> f,
          final A source,
          final Applicative<F> applicative) {
        final List<A> parentsFirst = new ArrayList<>();
        final List<Integer> childCounts = new ArrayList<>();
        collect(source, children, List::reversed, parentsFirst, childCounts);
        return applicative.map(
            modified -> rebuild(modified, childCounts, children, Function.identity()),
            traverseTrails(trails(parentsFirst, childCounts), f, applicative));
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
    collect(root, children, List::reversed, parentsFirst, childCounts);
    return rebuild(
        parentsFirst,
        childCounts,
        children,
        node -> Objects.requireNonNull(f.apply(node), "f must not return null"));
  }

  /**
   * Rewrites a nested tree from the leaves up, as {@link #transform(Lens, Function, Object)} does,
   * where the new value of each node is an effect: one looked up in a service, numbered from a
   * {@code State} counter, or checked by a step that can fail.
   *
   * <p>{@code f} is given each node holding its rewritten children, as an unmodifiable list. The
   * effects run one after another: a node's children before the node, and siblings in list order.
   * Each is chained on the last through {@link Monad#flatMap}, so a monad that stops at a failure,
   * as with an empty {@code Optional} or a {@code Left}, stops calling {@code f} there. With a
   * monad that has several results, such as {@code List}, {@code f} is called again for each result
   * of the nodes before.
   *
   * <p>The nodes must form a tree, as for {@code nested}. The walk keeps its own stack, and the
   * binds are split in halves, so they nest only as deep as the logarithm of the number of nodes.
   * Whether a large tree overflows the thread's stack then depends on the monad's {@code flatMap}.
   * {@code VStream} is safe with it. {@code Stream} overflows on a large tree even so, because
   * Java's own {@code Stream.flatMap} overflows on a long chain of calls.
   *
   * <p>Example:
   *
   * <pre>{@code
   * record Folder(String name, long size, List<Folder> children) {}
   *
   * // each folder's size becomes its own plus the totals below it, and the first negative size fails
   * Kind<EitherKind.Witness<String>, Folder> totalled =
   *     TreeTraversals.transformM(
   *         children,
   *         folder ->
   *             EITHER.widen(
   *                 folder.size() < 0
   *                     ? Either.left(folder.name() + " has a negative size")
   *                     : Either.right(withTotal(folder))),
   *         root,
   *         EitherMonad.instance());
   * }</pre>
   *
   * @param children A lens onto a node's immediate children, none of them null: an empty list,
   *     never null, for a node with none.
   * @param f Gives the effect that rewrites a node whose children have been rewritten, never null
   *     and never holding a null node.
   * @param root The root of the tree to rewrite.
   * @param monad Sequences the effects.
   * @param <F> The witness type of the monad.
   * @param <A> The node type.
   * @return The effect of rewriting the tree, holding the rewritten root.
   * @throws NullPointerException if {@code children}, {@code f} or {@code monad} is null, or if
   *     {@code f} returns null or an effect holding null. A monad that runs later throws the last
   *     two when run.
   */
  public static <F extends WitnessArity<TypeArity.Unary>, A> Kind<F, A> transformM(
      final Lens<A, List<A>> children,
      final Function<? super A, ? extends Kind<F, A>> f,
      final A root,
      final Monad<F> monad) {
    Objects.requireNonNull(children, "children must not be null");
    Objects.requireNonNull(f, "f must not be null");
    Objects.requireNonNull(monad, "monad must not be null");
    final List<A> childrenFirst = new ArrayList<>();
    final List<Integer> childCounts = new ArrayList<>();
    // Pushing siblings in list order lists them mirrored, which reversed is children first
    collect(root, children, UnaryOperator.identity(), childrenFirst, childCounts);
    Collections.reverse(childrenFirst);
    Collections.reverse(childCounts);
    final EffectfulWalk<F, A> walk =
        new EffectfulWalk<>(childrenFirst, childCounts, children, f, monad);
    final Done<A> none = new Done<>(null, null);
    final Kind<F, Done<A>> done =
        monad.flatMap(start -> walk.run(start, 0, childrenFirst.size()), monad.of(none));
    return monad.map(last -> Objects.requireNonNull(last.head()), done);
  }

  /**
   * Rewrites a nested tree from the leaves up until {@code rule} gives empty at every node: for a
   * simplifier whose rules feed each other, where one pass is not enough.
   *
   * <p>A node's children are rewritten first, and {@code rule} is then given the node holding them.
   * When the rule gives a node back, that node's children are rewritten in their turn, and the rule
   * is tried on the result. The walk remembers by identity each node it has finished, so a result
   * that reuses finished subtrees does not walk them again. Where no rule fires, the root returned
   * is the one given.
   *
   * <p>A rule that cycles or grows for ever never returns. A rule that returns the node it was
   * given is refused, so return {@code Optional.empty()} to leave a node as it is. The rule must be
   * pure: a node that is finished is not offered to it again. A finished node is remembered until
   * the rewrite ends, so one that a later firing drops from the tree stays in memory until then.
   *
   * <p>The nodes must form a tree, as for {@code nested}. The walk keeps its own stack, so a deep
   * tree cannot overflow the thread's.
   *
   * <p>Example:
   *
   * <pre>{@code
   * record Expr(String op, List<Expr> operands) {}
   *
   * // "not(not(x))" becomes "x", wherever it appears and however many times over
   * Expr simplified =
   *     TreeTraversals.rewrite(
   *         operands,
   *         expr ->
   *             expr.op().equals("not") && expr.operands().getFirst().op().equals("not")
   *                 ? Optional.of(expr.operands().getFirst().operands().getFirst())
   *                 : Optional.empty(),
   *         root);
   * }</pre>
   *
   * @param children A lens onto a node's immediate children, none of them null: an empty list,
   *     never null, for a node with none.
   * @param rule Gives the node to put in this one's place, or empty, never null, to leave it.
   * @param root The root of the tree to rewrite.
   * @param <A> The node type.
   * @return The rewritten root.
   * @throws NullPointerException if {@code children} or {@code rule} is null, or if {@code rule}
   *     returns null.
   * @throws IllegalArgumentException if {@code rule} returns the node it was given.
   */
  public static <A> A rewrite(
      final Lens<A, List<A>> children, final Function<? super A, Optional<A>> rule, final A root) {
    Objects.requireNonNull(children, "children must not be null");
    Objects.requireNonNull(rule, "rule must not be null");
    final Set<A> finished = Collections.newSetFromMap(new IdentityHashMap<>());
    final Deque<Frame<A>> path = new ArrayDeque<>();
    path.push(Frame.of(children, root));
    while (true) {
      final Frame<A> frame = path.element();
      if (frame.done().size() < frame.kids().size()) {
        final A kid =
            Objects.requireNonNull(
                frame.kids().get(frame.done().size()), "children must not contain null");
        if (finished.contains(kid)) {
          frame.done().add(kid);
        } else {
          path.push(Frame.of(children, kid));
        }
        continue;
      }
      final A node =
          frame.changed()
              ? children.set(Collections.unmodifiableList(frame.done()), frame.node())
              : frame.node();
      final Optional<A> fired =
          Objects.requireNonNull(rule.apply(node), "rule must not return null");
      final A result = fired.orElse(node);
      if (fired.isPresent()) {
        if (result == node) {
          // The node is left out of the message: a record's toString recurses
          throw new IllegalArgumentException(
              "rule must not return the node it was given:"
                  + " return Optional.empty() to leave it as it is");
        }
        if (!finished.contains(result)) {
          path.pop();
          path.push(Frame.of(children, result));
          continue;
        }
      }
      finished.add(result);
      path.pop();
      if (path.isEmpty()) {
        return result;
      }
      path.element().done().add(result);
    }
  }

  /**
   * Lists the nodes of a tree parents first, and beside each the number of children it has, which
   * is what {@link #rebuild} needs to put the tree back together. A node's children are pushed in
   * the order {@code pushOrder} gives: {@code List::reversed} lists siblings in list order.
   */
  private static <A> void collect(
      final A source,
      final Lens<A, List<A>> children,
      final UnaryOperator<List<A>> pushOrder,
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
      for (final A kid : pushOrder.apply(kids)) {
        pending.push(Objects.requireNonNull(kid, "children must not contain null"));
      }
    }
  }

  /** The rewritten subtrees no parent has claimed yet, newest first. A value can run again. */
  private record Done<A>(@Nullable A head, @Nullable Done<A> tail) {}

  /** What {@link #transformM} walks: the nodes children first, siblings in list order. */
  private record EffectfulWalk<F extends WitnessArity<TypeArity.Unary>, A>(
      List<A> childrenFirst,
      List<Integer> childCounts,
      Lens<A, List<A>> children,
      Function<? super A, ? extends Kind<F, A>> f,
      Monad<F> monad) {

    /**
     * Rewrites the nodes from {@code from} up to {@code to}. The second half is built inside the
     * first's bind, so that the binds nest about log n deep and not n.
     */
    Kind<F, Done<A>> run(final Done<A> done, final int from, final int to) {
      if (to - from == 1) {
        return visit(done, from);
      }
      final int middle = (from + to) >>> 1;
      return monad.flatMap(after -> run(after, middle, to), run(done, from, middle));
    }

    /** Rewrites one node: claims its children's results and adds its own. */
    private Kind<F, Done<A>> visit(final Done<A> done, final int index) {
      final int count = childCounts.get(index);
      final List<A> kids = new ArrayList<>(count);
      Done<A> rest = done;
      for (int child = 0; child < count; child++) {
        kids.add(Objects.requireNonNull(rest.head()));
        rest = Objects.requireNonNull(rest.tail());
      }
      Collections.reverse(kids);
      final Done<A> below = rest;
      final A node = children.set(Collections.unmodifiableList(kids), childrenFirst.get(index));
      return monad.map(
          result -> new Done<>(Objects.requireNonNull(result, "f must not return null"), below),
          Objects.requireNonNull(f.apply(node), "f must not return null"));
    }
  }

  /** A node {@link #rewrite} is working on: its children, and those of them already rewritten. */
  private record Frame<A>(A node, List<A> kids, List<A> done) {

    static <A> Frame<A> of(final Lens<A, List<A>> children, final A node) {
      final List<A> kids =
          new ArrayList<>(
              Objects.requireNonNull(children.get(node), "children must not return null"));
      return new Frame<>(node, kids, new ArrayList<>(kids.size()));
    }

    boolean changed() {
      for (int index = 0; index < kids.size(); index++) {
        if (done.get(index) != kids.get(index)) {
          return true;
        }
      }
      return false;
    }
  }

  /**
   * Gives each node listed by {@link #collect} its trail. The walk lists a node's children after
   * it, so the parent of each node is the most recent one still owed a child.
   */
  private static <A> List<Trail<A>> trails(
      final List<A> parentsFirst, final List<Integer> childCounts) {
    final List<Trail<A>> trails = new ArrayList<>(parentsFirst.size());
    final Deque<Trail<A>> parents = new ArrayDeque<>();
    for (int index = 0; index < parentsFirst.size(); index++) {
      final Trail<A> trail = new Trail<>(parentsFirst.get(index), parents.poll());
      trails.add(trail);
      for (int child = 0; child < childCounts.get(index); child++) {
        parents.push(trail);
      }
    }
    return trails;
  }

  /** Traverses the nodes of a list of trails, combining effects as {@code forList()} does. */
  private static <F extends WitnessArity<TypeArity.Unary>, A> Kind<F, List<A>> traverseTrails(
      final List<Trail<A>> trails,
      final BiFunction<Trail<A>, A, Kind<F, A>> f,
      final Applicative<F> applicative) {
    return applicative.map(
        ListKindHelper.LIST::narrow,
        ListTraverse.INSTANCE.traverse(
            applicative,
            (Trail<A> trail) -> f.apply(trail, trail.node()),
            ListKindHelper.LIST.widen(trails)));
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
      // For nested and nestedIndexed, the nodes are what the caller's function returned
      final A node = Objects.requireNonNull(parentsFirst.get(index), "f must not return null");
      built.push(rebuilt.apply(children.set(Collections.unmodifiableList(kids), node)));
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
        final int[] order = depthFirstOrder(rows, key, parentKey, null);
        final int[] visitOf = visitOf(order);
        final List<A> depthFirst = Arrays.stream(order).mapToObj(rows::get).toList();
        return applicative.map(
            modified -> inSourceOrder(modified, visitOf),
            inOrder.modifyF(f, depthFirst, applicative));
      }
    };
  }

  /**
   * Creates an {@code IndexedTraversal} that focuses on every row of a flat list in which each row
   * names its parent, as {@link #rows(Function, Function)} does, with each row's {@link Trail} as
   * its index: the row's depth, and its ancestors as the source holds them.
   *
   * <p>A row that starts a tree has depth zero and no ancestors. Among rows that no root reaches,
   * the one the walk starts from has depth zero and no ancestors too, although its parent is in the
   * list. The rows visited below it count their depth from there.
   *
   * <p>With the index dropped, this is {@code rows(key, parentKey)}: see it for the order, the laws
   * and what the walk does with a cycle or a shared key.
   *
   * <p>Example:
   *
   * <pre>{@code
   * record Row(String id, Optional<String> parentId, String label) {}
   *
   * IndexedTraversal<Trail<Row>, List<Row>, Row> depthFirst =
   *     TreeTraversals.rowsIndexed(Row::id, Row::parentId);
   *
   * // each label indented by its row's depth, in a list that keeps its order
   * List<Row> indented =
   *     IndexedTraversals.imodify(
   *         depthFirst,
   *         (trail, row) ->
   *             new Row(row.id(), row.parentId(), "  ".repeat(trail.depth()) + row.label()),
   *         rows);
   * }</pre>
   *
   * @param key Gives the key that identifies a row, never null.
   * @param parentKey Gives the key of a row's parent, or empty, never null, for a row that has
   *     none.
   * @param <K> The key type, compared with {@code equals} and {@code hashCode}, and inferred as for
   *     {@code rows}.
   * @param <A> The row type.
   * @return An {@code IndexedTraversal} over the rows of a list, in depth-first order, each with
   *     its trail.
   * @throws NullPointerException if {@code key} or {@code parentKey} is null.
   */
  public static <K, A> IndexedTraversal<Trail<A>, List<A>, A> rowsIndexed(
      final Function<? super A, ? extends K> key,
      final Function<? super A, ? extends Optional<K>> parentKey) {
    Objects.requireNonNull(key, "key must not be null");
    Objects.requireNonNull(parentKey, "parentKey must not be null");
    return new IndexedTraversal<>() {
      @Override
      public <F extends WitnessArity<TypeArity.Unary>> Kind<F, List<A>> imodifyF(
          final BiFunction<Trail<A>, A, Kind<F, A>> f,
          final List<A> source,
          final Applicative<F> applicative) {
        final List<A> rows = new ArrayList<>(source);
        final int[] parentOf = new int[rows.size()];
        Arrays.fill(parentOf, NO_PARENT);
        final int[] order = depthFirstOrder(rows, key, parentKey, parentOf);
        final int[] visitOf = visitOf(order);
        final List<Trail<A>> trails = new ArrayList<>(order.length);
        for (final int position : order) {
          final int parent = parentOf[position];
          trails.add(
              new Trail<>(
                  rows.get(position), parent == NO_PARENT ? null : trails.get(visitOf[parent])));
        }
        return applicative.map(
            modified -> inSourceOrder(modified, visitOf), traverseTrails(trails, f, applicative));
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
   * <p>The nodes are combined through {@link Monoid#combineMapped}, so a monoid with a linear
   * {@code combineAll}, such as {@link Monoids#list()}, folds in linear time. A node's children are
   * looked up when the node after it is asked for. A {@code combineAll} that reads its elements
   * more than once walks again on each reading, so for such a monoid the lookup is called more than
   * once for a node.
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
    checkReachable(key, children, maxDepth);
    return new Fold<>() {
      @Override
      public <M> M foldMap(
          final Monoid<M> monoid, final Function<? super A, ? extends M> f, final A source) {
        return monoid.combineMapped(() -> new Walk<K, A>(key, children, maxDepth, source), f);
      }
    };
  }

  /**
   * Creates a read-only {@code IndexedFold} that focuses on a node and every node reachable from it
   * through a lookup of children, with no limit on depth, each with its {@link Trail}. Equivalent
   * to {@link #reachableIndexed(Function, Function, int)} with a depth of {@link
   * Integer#MAX_VALUE}: see it for what the trail holds.
   *
   * @param key Gives the key that identifies a node, never null.
   * @param children Looks up a node's immediate children, none of them null: empty, never null, for
   *     a node with none.
   * @param <K> The key type, compared with {@code equals} and {@code hashCode}.
   * @param <A> The node type.
   * @return An {@code IndexedFold} over the start node and every node reachable from it.
   * @throws NullPointerException if {@code key} or {@code children} is null.
   */
  public static <K, A> IndexedFold<Trail<A>, A, A> reachableIndexed(
      final Function<? super A, ? extends K> key,
      final Function<? super A, ? extends Iterable<? extends A>> children) {
    return reachableIndexed(key, children, Integer.MAX_VALUE);
  }

  /**
   * Creates a read-only {@code IndexedFold} that focuses on a node and every node reachable from it
   * through a lookup of children, with no limit on depth, each with its {@link Trail}, where each
   * node is its own key. Equivalent to {@link #reachableIndexed(Function, Function)} with {@code
   * Function.identity()} for the key: see {@link #reachable(Function)} for when to pass a key.
   *
   * @param children Looks up a node's immediate children, none of them null: empty, never null, for
   *     a node with none.
   * @param <A> The node type, which is also its key.
   * @return An {@code IndexedFold} over the start node and every node reachable from it.
   * @throws NullPointerException if {@code children} is null.
   */
  public static <A> IndexedFold<Trail<A>, A, A> reachableIndexed(
      final Function<? super A, ? extends Iterable<? extends A>> children) {
    return reachableIndexed(Function.identity(), children);
  }

  /**
   * Creates a read-only {@code IndexedFold} that focuses on a node and every node reachable from it
   * through a lookup of children, no more than {@code maxDepth} steps away, each with its {@link
   * Trail}, where each node is its own key. Equivalent to {@link #reachableIndexed(Function,
   * Function, int)} with {@code Function.identity()} for the key: see {@link #reachable(Function,
   * int)} for when to pass a key.
   *
   * @param children Looks up a node's immediate children, none of them null: empty, never null, for
   *     a node with none.
   * @param maxDepth The greatest number of steps from the start node at which a node is visited.
   * @param <A> The node type, which is also its key.
   * @return An {@code IndexedFold} over the start node and the nodes reachable from it within the
   *     limit.
   * @throws NullPointerException if {@code children} is null.
   * @throws IllegalArgumentException if {@code maxDepth} is negative.
   */
  public static <A> IndexedFold<Trail<A>, A, A> reachableIndexed(
      final Function<? super A, ? extends Iterable<? extends A>> children, final int maxDepth) {
    return reachableIndexed(Function.identity(), children, maxDepth);
  }

  /**
   * Creates a read-only {@code IndexedFold} that focuses on a node and every node reachable from it
   * through a lookup of children, no more than {@code maxDepth} steps away, as {@link
   * #reachable(Function, Function, int)} does, with each node's {@link Trail} as its index: the
   * node's depth, and the nodes the walk came through to reach it.
   *
   * <p>The trail follows the path the walk takes, whose depth is the one {@code maxDepth} limits.
   * When a node can be reached by two paths, it has the trail of the first, in depth-first order,
   * even where the other is shorter.
   *
   * <p>With the index dropped, this is {@code reachable(key, children, maxDepth)}: see it for the
   * order, the visited keys and when the lookup is called. A search such as {@code findWithIndex}
   * or {@code exists} stops the walk, and the lookups, at its answer. As there, a monoid whose
   * {@code combineAll} reads its elements more than once has the lookup called again on each
   * reading.
   *
   * <p>Example:
   *
   * <pre>{@code
   * record Folder(String id, boolean hidden) {}
   *
   * IndexedFold<Trail<Folder>, Folder, Folder> subtree =
   *     TreeTraversals.reachableIndexed(Folder::id, folder -> childrenOf(folder.id()), 5);
   *
   * // the first folder found inside a hidden one, however far down
   * Optional<Pair<Trail<Folder>, Folder>> buried =
   *     subtree.findWithIndex(
   *         (trail, folder) -> trail.ancestors().stream().anyMatch(Folder::hidden), root);
   * }</pre>
   *
   * @param key Gives the key that identifies a node, never null.
   * @param children Looks up a node's immediate children, none of them null: empty, never null, for
   *     a node with none.
   * @param maxDepth The greatest number of steps from the start node at which a node is visited.
   * @param <K> The key type, compared with {@code equals} and {@code hashCode}.
   * @param <A> The node type.
   * @return An {@code IndexedFold} over the start node and the nodes reachable from it within the
   *     limit.
   * @throws NullPointerException if {@code key} or {@code children} is null.
   * @throws IllegalArgumentException if {@code maxDepth} is negative.
   */
  public static <K, A> IndexedFold<Trail<A>, A, A> reachableIndexed(
      final Function<? super A, ? extends K> key,
      final Function<? super A, ? extends Iterable<? extends A>> children,
      final int maxDepth) {
    checkReachable(key, children, maxDepth);
    return new IndexedFold<>() {
      @Override
      public <M> M ifoldMap(
          final Monoid<M> monoid,
          final BiFunction<? super Trail<A>, ? super A, ? extends M> f,
          final A source) {
        final Iterable<Trail<A>> found =
            () -> trailsOf(new Walk<K, A>(key, children, maxDepth, source));
        return monoid.combineMapped(found, trail -> f.apply(trail, trail.node()));
      }
    };
  }

  /** Refuses the arguments neither {@code reachable} nor {@code reachableIndexed} can walk with. */
  private static void checkReachable(
      final Function<?, ?> key, final Function<?, ?> children, final int maxDepth) {
    Objects.requireNonNull(key, "key must not be null");
    Objects.requireNonNull(children, "children must not be null");
    if (maxDepth < 0) {
      throw new IllegalArgumentException("maxDepth must not be negative: " + maxDepth);
    }
  }

  /** Gives each node of a walk its trail as the node is handed out, before any function runs. */
  private static <K, A> Iterator<Trail<A>> trailsOf(final Walk<K, A> walk) {
    final Deque<Trail<A>> trails = new ArrayDeque<>();
    return new Iterator<>() {
      @Override
      public boolean hasNext() {
        return walk.hasNext();
      }

      @Override
      public Trail<A> next() {
        final A node = walk.next();
        while (trails.size() > walk.depth()) {
          trails.pop();
        }
        final Trail<A> trail = new Trail<>(node, trails.peek());
        trails.push(trail);
        return trail;
      }
    };
  }

  /**
   * A node and every node its lookup reaches, parents before children, each key once. A node's
   * children are looked up only when the node after it is asked for, so a reader that stops, or
   * throws, causes no further lookup.
   */
  private static final class Walk<K, A> implements Iterator<A> {

    private final Function<? super A, ? extends K> key;
    private final Function<? super A, ? extends Iterable<? extends A>> children;
    private final int maxDepth;
    private final Set<K> visited = new HashSet<>();
    private final Deque<Iterator<? extends A>> path = new ArrayDeque<>();

    /** The node found and not yet handed out. */
    private @Nullable A upcoming;

    /** The node handed out whose children are still to be looked up. */
    private @Nullable A unopened;

    private Walk(
        final Function<? super A, ? extends K> key,
        final Function<? super A, ? extends Iterable<? extends A>> children,
        final int maxDepth,
        final A source) {
      this.key = key;
      this.children = children;
      this.maxDepth = maxDepth;
      path.push(List.of(source).iterator());
    }

    @Override
    public boolean hasNext() {
      if (upcoming == null) {
        upcoming = find();
      }
      return upcoming != null;
    }

    @Override
    public A next() {
      hasNext();
      final A node = upcoming;
      if (node == null) {
        throw new NoSuchElementException("the walk has no further node");
      }
      upcoming = null;
      if (path.size() <= maxDepth) {
        unopened = node;
      }
      return node;
    }

    /**
     * Gives the depth of the node {@code next} last handed out, until {@code hasNext} is called.
     */
    private int depth() {
      return path.size() - 1;
    }

    private @Nullable A find() {
      if (unopened != null) {
        path.push(
            Objects.requireNonNull(children.apply(unopened), "children must not return null")
                .iterator());
        unopened = null;
      }
      while (!path.isEmpty()) {
        final Iterator<? extends A> siblings = path.element();
        if (!siblings.hasNext()) {
          path.pop();
        } else {
          final A node = Objects.requireNonNull(siblings.next(), "children must not contain null");
          if (visited.add(Objects.requireNonNull(key.apply(node), "key must not return null"))) {
            return node;
          }
        }
      }
      return null;
    }
  }

  /**
   * Orders the positions of a list of rows depth-first: each root and its descendants in turn, then
   * whatever no root reaches. Every position appears exactly once. Where {@code parentOf} is given,
   * the position of its parent is written there for each row reached from one.
   */
  private static <K, A> int[] depthFirstOrder(
      final List<A> rows,
      final Function<? super A, ? extends K> key,
      final Function<? super A, ? extends Optional<K>> parentKey,
      final int @Nullable [] parentOf) {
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
              if (parentOf != null && !visited[child]) {
                parentOf[child] = position;
              }
            }
          }
        }
      }
    }
    return order;
  }

  /** Inverts an order: for each position in the source, when it is visited. */
  private static int[] visitOf(final int[] order) {
    final int[] visitOf = new int[order.length];
    for (int visit = 0; visit < order.length; visit++) {
      visitOf[order[visit]] = visit;
    }
    return visitOf;
  }

  /** Puts rows listed as they were visited back in the positions they were read from. */
  private static <A> List<A> inSourceOrder(final List<A> visited, final int[] visitOf) {
    return Arrays.stream(visitOf)
        .mapToObj(visit -> Objects.requireNonNull(visited.get(visit), "f must not return null"))
        .toList();
  }
}
