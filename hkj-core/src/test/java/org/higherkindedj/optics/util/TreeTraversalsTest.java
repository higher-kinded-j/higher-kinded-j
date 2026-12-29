// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.optics.util;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.higherkindedj.hkt.either.EitherKindHelper.EITHER;
import static org.higherkindedj.hkt.id.IdKindHelper.ID;
import static org.higherkindedj.hkt.io.IOKindHelper.IO_OP;
import static org.higherkindedj.hkt.vstream.VStreamKindHelper.VSTREAM;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.stream.IntStream;
import org.higherkindedj.hkt.Kind;
import org.higherkindedj.hkt.Monad;
import org.higherkindedj.hkt.Monoid;
import org.higherkindedj.hkt.Monoids;
import org.higherkindedj.hkt.Semigroup;
import org.higherkindedj.hkt.TypeArity;
import org.higherkindedj.hkt.Update;
import org.higherkindedj.hkt.WitnessArity;
import org.higherkindedj.hkt.either.Either;
import org.higherkindedj.hkt.either.EitherMonad;
import org.higherkindedj.hkt.id.Id;
import org.higherkindedj.hkt.id.IdKind;
import org.higherkindedj.hkt.id.IdMonad;
import org.higherkindedj.hkt.io.IO;
import org.higherkindedj.hkt.io.IOKind;
import org.higherkindedj.hkt.io.IOMonad;
import org.higherkindedj.hkt.list.ListKindHelper;
import org.higherkindedj.hkt.list.ListMonad;
import org.higherkindedj.hkt.optional.OptionalKind;
import org.higherkindedj.hkt.optional.OptionalKindHelper;
import org.higherkindedj.hkt.optional.OptionalMonad;
import org.higherkindedj.hkt.test.fixtures.CountingListMonoid;
import org.higherkindedj.hkt.validated.Validated;
import org.higherkindedj.hkt.validated.ValidatedKindHelper;
import org.higherkindedj.hkt.validated.ValidatedSelective;
import org.higherkindedj.hkt.vstream.VStream;
import org.higherkindedj.hkt.vstream.VStreamMonad;
import org.higherkindedj.optics.Fold;
import org.higherkindedj.optics.Lens;
import org.higherkindedj.optics.Traversal;
import org.higherkindedj.optics.indexed.IndexedFold;
import org.higherkindedj.optics.indexed.IndexedTraversal;
import org.higherkindedj.optics.indexed.Pair;
import org.higherkindedj.optics.laws.TraversalLaws;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

@DisplayName("TreeTraversals")
class TreeTraversalsTest {

  record Category(String name, List<Category> children) {
    static Category leaf(String name) {
      return new Category(name, List.of());
    }

    static Category of(String name, Category... children) {
      return new Category(name, List.of(children));
    }
  }

  record Row(String id, Optional<String> parentId, String label) {
    static Row root(String id) {
      return new Row(id, Optional.empty(), id);
    }

    static Row under(String parentId, String id) {
      return new Row(id, Optional.of(parentId), id);
    }
  }

  private static final Lens<Category, List<Category>> CHILDREN =
      Lens.of(Category::children, (category, kids) -> new Category(category.name(), kids));
  private static final Lens<Category, String> NAME =
      Lens.of(Category::name, (category, name) -> new Category(name, category.children()));
  private static final Lens<Row, String> LABEL =
      Lens.of(Row::label, (row, label) -> new Row(row.id(), row.parentId(), label));

  private static final Traversal<Category, Category> NODES = TreeTraversals.nested(CHILDREN);
  private static final Traversal<List<Row>, Row> ROWS = TreeTraversals.rows(Row::id, Row::parentId);

  private static final IndexedTraversal<Trail<Category>, Category, Category> INDEXED_NODES =
      TreeTraversals.nestedIndexed(CHILDREN);
  private static final IndexedTraversal<Trail<Row>, List<Row>, Row> INDEXED_ROWS =
      TreeTraversals.rowsIndexed(Row::id, Row::parentId);

  /** a(b(d, e), c(f)). */
  private static final Category TREE =
      Category.of(
          "a",
          Category.of("b", Category.leaf("d"), Category.leaf("e")),
          Category.of("c", Category.leaf("f")));

  private static List<String> names(List<Category> categories) {
    return categories.stream().map(Category::name).toList();
  }

  private static List<String> ids(List<Row> rows) {
    return rows.stream().map(Row::id).toList();
  }

  private static <A> Function<A, Kind<OptionalKind.Witness, A>> recording(List<A> seen) {
    return a -> {
      seen.add(a);
      return OptionalKindHelper.OPTIONAL.widen(Optional.of(a));
    };
  }

  /** A chain of {@code length} categories, each named after its level, the leaf "0". */
  private static Category chain(int length) {
    Category chain = Category.leaf("0");
    for (int level = 1; level < length; level++) {
      chain = Category.of(String.valueOf(level), chain);
    }
    return chain;
  }

  /** Renames a node to the number of levels at and below it. */
  private static Category levels(Category category) {
    int below =
        category.children().isEmpty() ? 0 : Integer.parseInt(category.children().getFirst().name());
    return new Category(String.valueOf(below + 1), category.children());
  }

  /** Each focus with its depth and its ancestors, as in {@code "d 2 [a, b]"}. */
  private static <A> List<String> located(List<Pair<Trail<A>, A>> found, Function<A, String> name) {
    return found.stream()
        .map(
            pair ->
                name.apply(pair.second())
                    + " "
                    + pair.first().depth()
                    + " "
                    + pair.first().ancestors().stream().map(name).toList())
        .toList();
  }

  /** Holds an indexed form with its index dropped to the plain one: foci, effects and rebuild. */
  private static <S, A> void assertReadsAndWritesAlike(
      Traversal<S, A> dropped, Traversal<S, A> plain, S source, Function<A, A> f) {
    assertThat(Traversals.getAll(dropped, source)).isEqualTo(Traversals.getAll(plain, source));
    assertThat(Traversals.modify(dropped, f, source))
        .isEqualTo(Traversals.modify(plain, f, source));

    List<A> seen = new ArrayList<>();
    List<A> plainSeen = new ArrayList<>();
    assertThat(
            OptionalKindHelper.OPTIONAL.narrow(
                dropped.modifyF(recording(seen), source, OptionalMonad.INSTANCE)))
        .contains(source);
    plain.modifyF(recording(plainSeen), source, OptionalMonad.INSTANCE);
    assertThat(seen).isEqualTo(plainSeen);
  }

  /** The traversal laws, for functions that read the index as well as the focus. */
  private static <I, S, A> void assertIndexedLaws(
      IndexedTraversal<I, S, A> traversal, S source, BiFunction<I, A, A> f, BiFunction<I, A, A> g) {
    TraversalLaws.assertIdentity(traversal.asTraversal(), source);
    assertThat(
            IndexedTraversals.imodify(
                traversal, g, IndexedTraversals.imodify(traversal, f, source)))
        .isEqualTo(
            IndexedTraversals.imodify(
                traversal, (index, a) -> g.apply(index, f.apply(index, a)), source));
  }

  @Nested
  @DisplayName("nested")
  class NestedTrees {

    @Test
    @DisplayName("reads the root and every descendant, parents before children")
    void readsEveryNodeParentsFirst() {
      assertThat(names(Traversals.getAll(NODES, TREE)))
          .containsExactly("a", "b", "d", "e", "c", "f");
    }

    @Test
    @DisplayName("focuses a leaf on its own")
    void focusesALeaf() {
      assertThat(Traversals.getAll(NODES, Category.leaf("x"))).containsExactly(Category.leaf("x"));
    }

    @Test
    @DisplayName("rewrites every node and keeps the shape")
    void rewritesEveryNode() {
      Category shouted = Traversals.modify(NODES.andThen(NAME), String::toUpperCase, TREE);

      assertThat(shouted)
          .isEqualTo(
              Category.of(
                  "A",
                  Category.of("B", Category.leaf("D"), Category.leaf("E")),
                  Category.of("C", Category.leaf("F"))));
    }

    @Test
    @DisplayName("runs effects parents before children")
    void runsEffectsParentsFirst() {
      List<Category> seen = new ArrayList<>();

      Kind<OptionalKind.Witness, Category> result =
          NODES.modifyF(recording(seen), TREE, OptionalMonad.INSTANCE);

      assertThat(names(seen)).containsExactly("a", "b", "d", "e", "c", "f");
      assertThat(OptionalKindHelper.OPTIONAL.narrow(result)).contains(TREE);
    }

    @Test
    @DisplayName("fails as a whole when one node fails")
    void failsAsAWholeWhenOneNodeFails() {
      Kind<OptionalKind.Witness, Category> result =
          NODES.modifyF(
              category ->
                  OptionalKindHelper.OPTIONAL.widen(
                      category.name().equals("e") ? Optional.empty() : Optional.of(category)),
              TREE,
              OptionalMonad.INSTANCE);

      assertThat(OptionalKindHelper.OPTIONAL.narrow(result)).isEmpty();
    }

    @Test
    @DisplayName("gives the function each node as the source holds it")
    void givesTheFunctionTheOriginalNode() {
      Category counted =
          Traversals.modify(
              NODES,
              category -> new Category(category.name() + category.children().size(), List.of()),
              TREE);

      assertThat(names(Traversals.getAll(NODES, counted)))
          .containsExactly("a2", "b2", "d0", "e0", "c1", "f0");
    }

    @Test
    @DisplayName("replaces whatever the function does to the children")
    void replacesTheFunctionsChildren() {
      Category result =
          Traversals.modify(
              NODES, category -> new Category(category.name(), List.of(Category.leaf("x"))), TREE);

      assertThat(result).isEqualTo(TREE);
    }

    @Test
    @DisplayName("obeys the traversal laws when composed onto another component")
    void obeysTheLawsOnAComponent() {
      TraversalLaws.assertTraversalLaws(
          NODES.andThen(NAME), TREE, String::toUpperCase, name -> name + "!");
    }

    @Test
    @DisplayName("obeys the traversal laws for functions that leave the children alone")
    void obeysTheLawsForFunctionsThatLeaveChildrenAlone() {
      TraversalLaws.assertTraversalLaws(
          NODES,
          TREE,
          category -> NAME.modify(String::toUpperCase, category),
          category -> NAME.modify(name -> name + "!", category));
    }

    @Test
    @DisplayName("loses fusion for a function that reads children another has changed")
    void losesFusionForAFunctionThatReadsChildren() {
      Function<Category, Category> addChild =
          category -> CHILDREN.modify(kids -> List.of(Category.leaf("x")), category);
      Function<Category, Category> countChildren =
          category -> NAME.set(String.valueOf(category.children().size()), category);
      Category leaf = Category.leaf("a");

      Category sequential =
          Traversals.modify(NODES, countChildren, Traversals.modify(NODES, addChild, leaf));
      Category fused = Traversals.modify(NODES, addChild.andThen(countChildren), leaf);

      assertThat(sequential).isEqualTo(Category.leaf("0"));
      assertThat(fused).isEqualTo(Category.leaf("1"));
    }

    @Test
    @DisplayName("walks and rebuilds a tree fifty thousand levels deep")
    void walksADeepTree() {
      Category chain = Category.leaf("0");
      for (int level = 1; level < 50_000; level++) {
        chain = Category.of(String.valueOf(level), chain);
      }

      Category marked = Traversals.modify(NODES.andThen(NAME), name -> name + "!", chain);

      List<Category> read = Traversals.getAll(NODES, marked);
      assertThat(read).hasSize(50_000);
      assertThat(read.getFirst().name()).isEqualTo("49999!");
      assertThat(read.getLast().name()).isEqualTo("0!");
    }

    @Test
    @DisplayName("gives each rebuilt node an unmodifiable list of children")
    void givesUnmodifiableChildren() {
      Category result = Traversals.modify(NODES, Function.identity(), TREE);

      assertThatThrownBy(() -> result.children().add(Category.leaf("x")))
          .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    @DisplayName("builds every result separately under an applicative with several outcomes")
    void buildsEveryOutcomeSeparately() {
      Category small = Category.of("a", Category.leaf("b"));

      List<Category> outcomes =
          ListKindHelper.LIST.narrow(
              NODES.modifyF(
                  category ->
                      ListKindHelper.LIST.widen(
                          List.of(category, NAME.modify(String::toUpperCase, category))),
                  small,
                  ListMonad.INSTANCE));

      assertThat(outcomes)
          .containsExactly(
              Category.of("a", Category.leaf("b")),
              Category.of("a", Category.leaf("B")),
              Category.of("A", Category.leaf("b")),
              Category.of("A", Category.leaf("B")));
    }

    @Test
    @DisplayName("rejects a lens that returns null")
    void rejectsALensThatReturnsNull() {
      Traversal<Category, Category> nulls =
          TreeTraversals.nested(Lens.of(category -> null, (category, kids) -> category));

      assertThatNullPointerException()
          .isThrownBy(() -> Traversals.getAll(nulls, TREE))
          .withMessage("children must not return null");
    }

    @Test
    @DisplayName("rejects a null child")
    void rejectsANullChild() {
      Category holed = new Category("a", Arrays.asList(Category.leaf("b"), null));

      assertThatNullPointerException()
          .isThrownBy(() -> Traversals.getAll(NODES, holed))
          .withMessage("children must not contain null");
    }

    @Test
    @DisplayName("rejects a function that returns null")
    void rejectsAFunctionThatReturnsNull() {
      assertThatNullPointerException()
          .isThrownBy(() -> Traversals.modify(NODES, category -> null, TREE))
          .withMessage("f must not return null");
    }

    @Test
    @DisplayName("rejects a null lens")
    void rejectsANullLens() {
      assertThatNullPointerException()
          .isThrownBy(() -> TreeTraversals.nested(null))
          .withMessage("children must not be null");
    }
  }

  @Nested
  @DisplayName("nestedIndexed")
  class NestedIndexed {

    @Test
    @DisplayName("gives each node its depth and its ancestors, parents before children")
    void givesEachNodeItsTrail() {
      assertThat(located(IndexedTraversals.toIndexedList(INDEXED_NODES, TREE), Category::name))
          .containsExactly(
              "a 0 []", "b 1 [a]", "d 2 [a, b]", "e 2 [a, b]", "c 1 [a]", "f 2 [a, c]");
    }

    @Test
    @DisplayName("is nested when its index is dropped")
    void isNestedWithoutItsIndex() {
      assertReadsAndWritesAlike(
          INDEXED_NODES.asTraversal(),
          NODES,
          TREE,
          category -> new Category(category.name() + category.children().size(), List.of()));
    }

    @Test
    @DisplayName("gives the ancestors as they were before the modify")
    void givesTheOriginalAncestors() {
      Category paths =
          IndexedTraversals.imodify(
              INDEXED_NODES,
              (trail, category) ->
                  NAME.set(String.join("", names(trail.ancestors())) + category.name(), category),
              TREE);

      assertThat(names(Traversals.getAll(NODES, paths)))
          .containsExactly("a", "ab", "abd", "abe", "ac", "acf");
    }

    @Test
    @DisplayName("focuses a whole level when filtered by depth")
    void focusesALevel() {
      Category result =
          IndexedTraversals.imodify(
              INDEXED_NODES.filterIndex(trail -> trail.depth() == 1),
              (_, category) -> NAME.modify(String::toUpperCase, category),
              TREE);

      assertThat(names(Traversals.getAll(NODES, result)))
          .containsExactly("a", "B", "d", "e", "C", "f");
    }

    @Test
    @DisplayName("obeys the traversal laws for functions that read the depth")
    void obeysTheLaws() {
      assertIndexedLaws(
          INDEXED_NODES.andThen(NAME.asTraversal()),
          TREE,
          (trail, name) -> name + trail.depth(),
          (trail, name) -> trail.depth() + name);
    }

    @Test
    @DisplayName("walks and rebuilds a tree fifty thousand levels deep")
    void walksADeepTree() {
      Category chain = Category.leaf("0");
      for (int level = 1; level < 50_000; level++) {
        chain = Category.of(String.valueOf(level), chain);
      }

      Category numbered =
          IndexedTraversals.imodify(
              INDEXED_NODES,
              (trail, category) -> NAME.set(String.valueOf(trail.depth()), category),
              chain);

      List<Pair<Trail<Category>, Category>> read =
          IndexedTraversals.toIndexedList(INDEXED_NODES, numbered);
      assertThat(read).hasSize(50_000);
      assertThat(read.getFirst().second().name()).isEqualTo("0");
      assertThat(read.getLast().second().name()).isEqualTo("49999");
      assertThat(read.getLast().first().ancestors()).hasSize(49_999);
    }

    @Test
    @DisplayName("rejects a function that returns null")
    void rejectsAFunctionThatReturnsNull() {
      assertThatNullPointerException()
          .isThrownBy(() -> IndexedTraversals.imodify(INDEXED_NODES, (_, _) -> null, TREE))
          .withMessage("f must not return null");
    }

    @Test
    @DisplayName("rejects what nested rejects")
    void rejectsWhatNestedRejects() {
      IndexedTraversal<Trail<Category>, Category, Category> nulls =
          TreeTraversals.nestedIndexed(Lens.of(category -> null, (category, kids) -> category));
      Category holed = new Category("a", Arrays.asList(Category.leaf("b"), null));

      assertThatNullPointerException()
          .isThrownBy(() -> TreeTraversals.nestedIndexed(null))
          .withMessage("children must not be null");
      assertThatNullPointerException()
          .isThrownBy(() -> IndexedTraversals.getAll(nulls, TREE))
          .withMessage("children must not return null");
      assertThatNullPointerException()
          .isThrownBy(() -> IndexedTraversals.getAll(INDEXED_NODES, holed))
          .withMessage("children must not contain null");
    }
  }

  @Nested
  @DisplayName("transform")
  class Transform {

    /** Appends the names of a node's children, as they are when the node is rewritten. */
    private static Category absorb(Category category) {
      return new Category(
          category.name() + String.join("", names(category.children())), category.children());
    }

    @Test
    @DisplayName("gives the function each node holding its rewritten children")
    void givesEachNodeItsRewrittenChildren() {
      Category result = TreeTraversals.transform(CHILDREN, Transform::absorb, TREE);

      assertThat(names(Traversals.getAll(NODES, result)))
          .containsExactly("abdecf", "bde", "d", "e", "cf", "f");
    }

    @Test
    @DisplayName("keeps what the function does to a node's children, where nested replaces it")
    void keepsTheChildrenTheFunctionReturns() {
      Function<Category, Category> dropLeaves =
          category ->
              new Category(
                  category.name(),
                  category.children().stream().filter(kid -> !kid.children().isEmpty()).toList());

      assertThat(TreeTraversals.transform(CHILDREN, dropLeaves, TREE))
          .isEqualTo(Category.leaf("a"));
      assertThat(Traversals.modify(NODES, dropLeaves, TREE)).isEqualTo(TREE);
    }

    @Test
    @DisplayName("returns an equal tree for a function that returns each node")
    void returnsAnEqualTreeForIdentity() {
      assertThat(TreeTraversals.transform(CHILDREN, Function.identity(), TREE)).isEqualTo(TREE);
    }

    @Test
    @DisplayName("calls the function once for a tree of one node")
    void rewritesASingleNode() {
      assertThat(TreeTraversals.transform(CHILDREN, Transform::absorb, Category.leaf("x")))
          .isEqualTo(Category.leaf("x"));
    }

    @Test
    @DisplayName("hands the function an unmodifiable list of children")
    void handsTheFunctionUnmodifiableChildren() {
      assertThatThrownBy(
              () ->
                  TreeTraversals.transform(
                      CHILDREN,
                      category -> {
                        category.children().add(Category.leaf("x"));
                        return category;
                      },
                      TREE))
          .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    @DisplayName("rewrites a tree fifty thousand levels deep")
    void rewritesADeepTree() {
      Category chain = Category.leaf("0");
      for (int level = 1; level < 50_000; level++) {
        chain = Category.of(String.valueOf(level), chain);
      }

      Category counted =
          TreeTraversals.transform(
              CHILDREN,
              category ->
                  new Category(
                      category.children().isEmpty()
                          ? "1"
                          : String.valueOf(
                              Integer.parseInt(category.children().getFirst().name()) + 1),
                      category.children()),
              chain);

      assertThat(counted.name()).isEqualTo("50000");
    }

    @Test
    @DisplayName("rejects a function that returns null")
    void rejectsAFunctionThatReturnsNull() {
      assertThatNullPointerException()
          .isThrownBy(() -> TreeTraversals.transform(CHILDREN, category -> null, TREE))
          .withMessage("f must not return null");
    }

    @Test
    @DisplayName("rejects a lens that returns null")
    void rejectsALensThatReturnsNull() {
      Lens<Category, List<Category>> nulls =
          Lens.of(category -> null, (category, kids) -> category);

      assertThatNullPointerException()
          .isThrownBy(() -> TreeTraversals.transform(nulls, Function.identity(), TREE))
          .withMessage("children must not return null");
    }

    @Test
    @DisplayName("rejects a null child")
    void rejectsANullChild() {
      Category holed = new Category("a", Arrays.asList(Category.leaf("b"), null));

      assertThatNullPointerException()
          .isThrownBy(() -> TreeTraversals.transform(CHILDREN, Function.identity(), holed))
          .withMessage("children must not contain null");
    }

    @Test
    @DisplayName("rejects a null lens and a null function")
    void rejectsNullArguments() {
      assertThatNullPointerException()
          .isThrownBy(() -> TreeTraversals.transform(null, Function.identity(), TREE))
          .withMessage("children must not be null");
      assertThatNullPointerException()
          .isThrownBy(() -> TreeTraversals.transform(CHILDREN, null, TREE))
          .withMessage("f must not be null");
    }
  }

  @Nested
  @DisplayName("transformM")
  class TransformM {

    private final List<String> called = new ArrayList<>();

    /** Logs a node's name when its effect runs, and appends the names of its children. */
    private Kind<IOKind.Witness, Category> logged(Category category) {
      return IO_OP.widen(
          IO.delay(
              () -> {
                called.add(category.name());
                return Transform.absorb(category);
              }));
    }

    private <F extends WitnessArity<TypeArity.Unary>> Kind<F, Category> levelled(
        Monad<F> monad, int length) {
      return TreeTraversals.transformM(
          CHILDREN, category -> monad.of(levels(category)), chain(length), monad);
    }

    @Test
    @DisplayName("runs a node's effects after its children's, siblings in list order")
    void runsEffectsChildrenFirst() {
      IO_OP
          .narrow(TreeTraversals.transformM(CHILDREN, this::logged, TREE, IOMonad.INSTANCE))
          .unsafeRunSync();

      assertThat(called).containsExactly("d", "e", "b", "f", "c", "a");
    }

    @Test
    @DisplayName("gives the function each node holding its rewritten children")
    void givesEachNodeItsRewrittenChildren() {
      Category result =
          ID.unwrap(
              TreeTraversals.transformM(
                  CHILDREN,
                  category -> Id.of(Transform.absorb(category)),
                  TREE,
                  IdMonad.instance()));

      assertThat(names(Traversals.getAll(NODES, result)))
          .containsExactly("abdecf", "bde", "d", "e", "cf", "f");
    }

    @Test
    @DisplayName("hands the function an unmodifiable list of children")
    void handsTheFunctionUnmodifiableChildren() {
      assertThatThrownBy(
              () ->
                  TreeTraversals.transformM(
                      CHILDREN,
                      category -> {
                        category.children().add(Category.leaf("x"));
                        return Id.of(category);
                      },
                      TREE,
                      IdMonad.instance()))
          .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    @DisplayName("stops calling the function at the first Left")
    void stopsAtTheFirstLeft() {
      Either<String, Category> result =
          EITHER.narrow(
              TreeTraversals.transformM(
                  CHILDREN,
                  category -> {
                    called.add(category.name());
                    return EITHER.widen(
                        category.name().equals("b")
                            ? Either.<String, Category>left("no b")
                            : Either.<String, Category>right(category));
                  },
                  TREE,
                  EitherMonad.<String>instance()));

      assertThat(result).isEqualTo(Either.left("no b"));
      assertThat(called).containsExactly("d", "e", "b");
    }

    @Test
    @DisplayName("stops calling the function at the first empty Optional")
    void stopsAtTheFirstEmptyOptional() {
      Kind<OptionalKind.Witness, Category> result =
          TreeTraversals.transformM(
              CHILDREN,
              category -> {
                called.add(category.name());
                return OptionalKindHelper.OPTIONAL.widen(
                    Optional.of(category).filter(found -> !found.name().equals("e")));
              },
              TREE,
              OptionalMonad.INSTANCE);

      assertThat(OptionalKindHelper.OPTIONAL.narrow(result)).isEmpty();
      assertThat(called).containsExactly("d", "e");
    }

    @Test
    @DisplayName("calls the function again for each earlier result of a List")
    void callsTheFunctionForEachEarlierResult() {
      Category pair = Category.of("a", Category.leaf("b"));

      List<Category> results =
          ListKindHelper.LIST.narrow(
              TreeTraversals.transformM(
                  CHILDREN,
                  category -> {
                    called.add(category.name());
                    return ListKindHelper.LIST.widen(
                        List.of(category, NAME.modify(String::toUpperCase, category)));
                  },
                  pair,
                  ListMonad.INSTANCE));

      assertThat(results)
          .containsExactly(
              Category.of("a", Category.leaf("b")),
              Category.of("A", Category.leaf("b")),
              Category.of("a", Category.leaf("B")),
              Category.of("A", Category.leaf("B")));
      assertThat(called).containsExactly("b", "a", "a");
    }

    @Test
    @DisplayName("calls the function of a lazy monad only when its value is run")
    void defersTheFunctionUntilTheValueIsRun() {
      IO<Category> value =
          IO_OP.narrow(
              TreeTraversals.transformM(
                  CHILDREN,
                  category -> {
                    called.add(category.name());
                    return IO_OP.widen(IO.delay(() -> category));
                  },
                  TREE,
                  IOMonad.INSTANCE));

      assertThat(called).isEmpty();
      value.unsafeRunSync();
      assertThat(called).containsExactly("d", "e", "b", "f", "c", "a");
    }

    @Test
    @DisplayName("refuses a null from the function of a lazy monad when its value is run")
    void refusesANullFromALazyFunctionWhenRun() {
      IO<Category> value =
          IO_OP.narrow(
              TreeTraversals.transformM(CHILDREN, category -> null, TREE, IOMonad.INSTANCE));

      assertThatNullPointerException()
          .isThrownBy(value::unsafeRunSync)
          .withMessage("f must not return null");
    }

    @Test
    @DisplayName("gives the same result each time its value is run")
    void runsAValueTwice() {
      IO<Category> value =
          IO_OP.narrow(TreeTraversals.transformM(CHILDREN, this::logged, TREE, IOMonad.INSTANCE));

      Category first = value.unsafeRunSync();
      Category second = value.unsafeRunSync();

      assertThat(second).isEqualTo(first);
      assertThat(first.name()).isEqualTo("abdecf");
      assertThat(called)
          .containsExactly("d", "e", "b", "f", "c", "a", "d", "e", "b", "f", "c", "a");
    }

    @Test
    @DisplayName("gives the same result to a run started from inside its own function")
    void runsAValueFromInsideItsFunction() {
      List<IO<Category>> self = new ArrayList<>();
      List<Category> inner = new ArrayList<>();
      self.add(
          IO_OP.narrow(
              TreeTraversals.transformM(
                  CHILDREN,
                  category ->
                      IO_OP.widen(
                          IO.delay(
                              () -> {
                                if (category.name().equals("e") && called.isEmpty()) {
                                  called.add("e");
                                  inner.add(self.getFirst().unsafeRunSync());
                                }
                                return Transform.absorb(category);
                              })),
                  TREE,
                  IOMonad.INSTANCE)));

      Category outer = self.getFirst().unsafeRunSync();

      assertThat(outer).isEqualTo(TreeTraversals.transform(CHILDREN, Transform::absorb, TREE));
      assertThat(inner).containsExactly(outer);
    }

    @Test
    @DisplayName("rewrites a tree fifty thousand levels deep under Id")
    void rewritesADeepTreeUnderId() {
      assertThat(ID.unwrap(levelled(IdMonad.instance(), 50_000)).name()).isEqualTo("50000");
    }

    @Test
    @DisplayName("rewrites a tree fifty thousand levels deep under IO")
    void rewritesADeepTreeUnderIO() {
      assertThat(IO_OP.narrow(levelled(IOMonad.INSTANCE, 50_000)).unsafeRunSync().name())
          .isEqualTo("50000");
    }

    @Test
    @DisplayName("rewrites a tree fifty thousand levels deep under VStream")
    void rewritesADeepTreeUnderVStream() {
      VStream<Category> stream = VSTREAM.narrow(levelled(VStreamMonad.INSTANCE, 50_000));

      assertThat(stream.toList().run()).extracting(Category::name).containsExactly("50000");
    }

    @Test
    @DisplayName("rejects a function that returns null, or an effect holding null")
    void rejectsAFunctionThatReturnsNull() {
      assertThatNullPointerException()
          .isThrownBy(
              () -> TreeTraversals.transformM(CHILDREN, category -> null, TREE, IdMonad.instance()))
          .withMessage("f must not return null");
      assertThatNullPointerException()
          .isThrownBy(
              () ->
                  TreeTraversals.transformM(
                      CHILDREN, category -> Id.of(null), TREE, IdMonad.instance()))
          .withMessage("f must not return null");
    }

    @Test
    @DisplayName("rejects what transform rejects, and a null monad")
    void rejectsNullArguments() {
      Function<Category, Kind<IdKind.Witness, Category>> same = Id::of;
      Lens<Category, List<Category>> nulls =
          Lens.of(category -> null, (category, kids) -> category);
      Category holed = new Category("a", Arrays.asList(Category.leaf("b"), null));

      assertThatNullPointerException()
          .isThrownBy(() -> TreeTraversals.transformM(null, same, TREE, IdMonad.instance()))
          .withMessage("children must not be null");
      assertThatNullPointerException()
          .isThrownBy(() -> TreeTraversals.transformM(CHILDREN, null, TREE, IdMonad.instance()))
          .withMessage("f must not be null");
      assertThatNullPointerException()
          .isThrownBy(() -> TreeTraversals.transformM(CHILDREN, same, TREE, null))
          .withMessage("monad must not be null");
      assertThatNullPointerException()
          .isThrownBy(() -> TreeTraversals.transformM(nulls, same, TREE, IdMonad.instance()))
          .withMessage("children must not return null");
      assertThatNullPointerException()
          .isThrownBy(() -> TreeTraversals.transformM(CHILDREN, same, holed, IdMonad.instance()))
          .withMessage("children must not contain null");
    }
  }

  @Nested
  @DisplayName("rewrite")
  class Rewrite {

    private static final String SAME_NODE =
        "rule must not return the node it was given: return Optional.empty() to leave it as it is";

    private final List<String> offered = new ArrayList<>();

    /** Records each node offered, and renames it as {@code renames} says, where it does. */
    private Function<Category, Optional<Category>> renaming(Map<String, String> renames) {
      return category -> {
        offered.add(category.name());
        return Optional.ofNullable(renames.get(category.name()))
            .map(name -> new Category(name, category.children()));
      };
    }

    @Test
    @DisplayName("offers the rule children first, and returns an unchanged tree as it was")
    void offersChildrenFirst() {
      assertThat(TreeTraversals.rewrite(CHILDREN, renaming(Map.of()), TREE)).isSameAs(TREE);
      assertThat(offered).containsExactly("d", "e", "b", "f", "c", "a");
    }

    @Test
    @DisplayName("gives the rule each node holding its rewritten children")
    void givesEachNodeItsRewrittenChildren() {
      Category result =
          TreeTraversals.rewrite(
              CHILDREN,
              category ->
                  category.name().endsWith("!")
                      ? Optional.empty()
                      : Optional.of(
                          new Category(
                              Transform.absorb(category).name() + "!", category.children())),
              TREE);

      assertThat(result.name()).isEqualTo("abd!e!!cf!!!");
    }

    @Test
    @DisplayName("tries the rule on its own results until it gives empty")
    void triesTheRuleOnItsResults() {
      Category result =
          TreeTraversals.rewrite(
              CHILDREN, renaming(Map.of("p", "q", "q", "r")), Category.leaf("p"));

      assertThat(result).isEqualTo(Category.leaf("r"));
      assertThat(offered).containsExactly("p", "q", "r");
    }

    @Test
    @DisplayName("rewrites a result's new children before trying the rule on it again")
    void rewritesNewChildrenFirst() {
      Function<Category, Optional<Category>> renaming = renaming(Map.of("x", "y"));

      Category result =
          TreeTraversals.rewrite(
              CHILDREN,
              category -> {
                Optional<Category> renamed = renaming.apply(category);
                return category.name().equals("r")
                    ? Optional.of(Category.of("t", Category.leaf("x")))
                    : renamed;
              },
              Category.of("r", Category.leaf("s")));

      assertThat(result).isEqualTo(Category.of("t", Category.leaf("y")));
      assertThat(offered).containsExactly("s", "r", "x", "y", "t");
    }

    @Test
    @DisplayName("does not walk again the finished subtrees a result reuses")
    void doesNotWalkAReusedSubtreeAgain() {
      Category result = TreeTraversals.rewrite(CHILDREN, renaming(Map.of("a", "z")), TREE);

      assertThat(result.children()).isEqualTo(TREE.children());
      assertThat(offered).containsExactly("d", "e", "b", "f", "c", "a", "z");
    }

    @Test
    @DisplayName("takes a finished subtree a rule returns without offering it again")
    void takesAFinishedResultAsItIs() {
      Category child = Category.leaf("b");

      Category result =
          TreeTraversals.rewrite(
              CHILDREN,
              category -> {
                offered.add(category.name());
                return category.children().stream().findFirst();
              },
              Category.of("a", child));

      assertThat(result).isSameAs(child);
      assertThat(offered).containsExactly("b", "a");
    }

    @Test
    @DisplayName("remembers finished nodes by identity, not by equals")
    void remembersByIdentity() {
      TreeTraversals.rewrite(
          CHILDREN, renaming(Map.of()), Category.of("a", Category.leaf("x"), Category.leaf("x")));

      assertThat(offered).containsExactly("x", "x", "a");
    }

    @Test
    @DisplayName("refuses a rule that returns the node it was given")
    void refusesTheSameNode() {
      // once only, so that a walk which takes the node back ends and does not run for ever
      assertThatIllegalArgumentException()
          .isThrownBy(
              () ->
                  TreeTraversals.rewrite(
                      CHILDREN,
                      category ->
                          Optional.of(category)
                              .filter(it -> offered.add(it.name()) && offered.size() == 1),
                      TREE))
          .withMessage(SAME_NODE);
    }

    @Test
    @DisplayName("refuses the same node at the top of a deep tree without printing it")
    void refusesTheSameNodeOfADeepTree() {
      Category deep = chain(50_000);

      assertThatIllegalArgumentException()
          .isThrownBy(
              () ->
                  TreeTraversals.rewrite(
                      CHILDREN,
                      category ->
                          Optional.of(category)
                              .filter(it -> it.name().equals("49999") && offered.isEmpty())
                              .map(
                                  it -> {
                                    offered.add(it.name());
                                    return it;
                                  }),
                      deep))
          .withMessage(SAME_NODE);
    }

    @Test
    @DisplayName("rewrites every node of a tree fifty thousand levels deep")
    void rewritesADeepTree() {
      Category result =
          TreeTraversals.rewrite(
              CHILDREN,
              category ->
                  category.name().startsWith("=")
                      ? Optional.empty()
                      : Optional.of(new Category("=" + category.name(), category.children())),
              chain(50_000));

      assertThat(Traversals.getAll(NODES, result))
          .hasSize(50_000)
          .allMatch(category -> category.name().startsWith("="));
    }

    @Test
    @DisplayName("rejects a rule that returns null")
    void rejectsARuleThatReturnsNull() {
      assertThatNullPointerException()
          .isThrownBy(() -> TreeTraversals.rewrite(CHILDREN, category -> null, TREE))
          .withMessage("rule must not return null");
    }

    @Test
    @DisplayName("rejects a null lens, a null rule, and what transform rejects of a tree")
    void rejectsNullArguments() {
      Function<Category, Optional<Category>> none = category -> Optional.empty();
      Lens<Category, List<Category>> nulls =
          Lens.of(category -> null, (category, kids) -> category);
      Category holed = new Category("a", Arrays.asList(Category.leaf("b"), null));

      assertThatNullPointerException()
          .isThrownBy(() -> TreeTraversals.rewrite(null, none, TREE))
          .withMessage("children must not be null");
      assertThatNullPointerException()
          .isThrownBy(() -> TreeTraversals.rewrite(CHILDREN, null, TREE))
          .withMessage("rule must not be null");
      assertThatNullPointerException()
          .isThrownBy(() -> TreeTraversals.rewrite(nulls, none, TREE))
          .withMessage("children must not return null");
      assertThatNullPointerException()
          .isThrownBy(() -> TreeTraversals.rewrite(CHILDREN, none, holed))
          .withMessage("children must not contain null");
    }
  }

  @Nested
  @DisplayName("rows")
  class FlatRows {

    /** a(b(d, e), c(f)) with children listed before their parents. */
    private static final List<Row> SHUFFLED =
        List.of(
            Row.under("c", "f"),
            Row.under("b", "d"),
            Row.under("a", "c"),
            Row.under("b", "e"),
            Row.root("a"),
            Row.under("a", "b"));

    @Test
    @DisplayName("reads rows depth-first, siblings in list order")
    void readsRowsDepthFirst() {
      assertThat(ids(Traversals.getAll(ROWS, SHUFFLED)))
          .containsExactly("a", "c", "f", "b", "d", "e");
    }

    @Test
    @DisplayName("reads several trees in the order their roots are listed")
    void readsSeveralTrees() {
      List<Row> forest =
          List.of(Row.under("y", "y1"), Row.root("x"), Row.root("y"), Row.under("x", "x1"));

      assertThat(ids(Traversals.getAll(ROWS, forest))).containsExactly("x", "x1", "y", "y1");
    }

    @Test
    @DisplayName("writes each row back to the position it was read from")
    void writesRowsBackInPlace() {
      Traversal<List<Row>, String> labels = ROWS.andThen(LABEL);

      List<Row> result = Traversals.modify(labels, String::toUpperCase, SHUFFLED);

      assertThat(result)
          .isEqualTo(
              Traversals.modify(
                  Traversals.<Row>forList().andThen(LABEL), String::toUpperCase, SHUFFLED));
      assertThat(ids(result)).containsExactly("f", "d", "c", "e", "a", "b");
      assertThat(result).extracting(Row::label).containsExactly("F", "D", "C", "E", "A", "B");
    }

    @Test
    @DisplayName("returns an unmodifiable list")
    void returnsAnUnmodifiableList() {
      List<Row> result = Traversals.modify(ROWS, Function.identity(), SHUFFLED);

      assertThatThrownBy(() -> result.add(Row.root("z")))
          .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    @DisplayName("focuses nothing in an empty list")
    void focusesNothingInAnEmptyList() {
      assertThat(Traversals.getAll(ROWS, List.of())).isEmpty();
      assertThat(Traversals.modify(ROWS, Function.identity(), List.<Row>of())).isEmpty();
    }

    @Test
    @DisplayName("runs effects depth-first")
    void runsEffectsDepthFirst() {
      List<Row> seen = new ArrayList<>();

      Kind<OptionalKind.Witness, List<Row>> result =
          ROWS.modifyF(recording(seen), SHUFFLED, OptionalMonad.INSTANCE);

      assertThat(ids(seen)).containsExactly("a", "c", "f", "b", "d", "e");
      assertThat(OptionalKindHelper.OPTIONAL.narrow(result)).contains(SHUFFLED);
    }

    @Test
    @DisplayName("treats a row whose parent is not in the list as a root")
    void treatsAnAbsentParentAsARoot() {
      List<Row> subtree = List.of(Row.under("b", "d"), Row.under("a", "b"), Row.under("b", "e"));

      assertThat(ids(Traversals.getAll(ROWS, subtree))).containsExactly("b", "d", "e");
    }

    @Test
    @DisplayName("visits the rows of a parent cycle once each, after the trees")
    void visitsACycleOnce() {
      List<Row> rows =
          List.of(
              Row.under("q", "p"),
              Row.under("p", "q"),
              Row.under("a", "b"),
              Row.root("a"),
              Row.under("p", "r"));

      assertThat(ids(Traversals.getAll(ROWS, rows))).containsExactly("a", "b", "p", "q", "r");
    }

    @Test
    @DisplayName("visits a row that is its own parent once")
    void visitsASelfParentOnce() {
      List<Row> rows = List.of(Row.under("s", "s"), Row.under("s", "t"));

      assertThat(ids(Traversals.getAll(ROWS, rows))).containsExactly("s", "t");
    }

    @Test
    @DisplayName("visits a row hanging off a cycle before the cycle when it is listed first")
    void visitsARowHangingOffACycleInListOrder() {
      List<Row> rows = List.of(Row.under("p", "r"), Row.under("q", "p"), Row.under("p", "q"));

      assertThat(ids(Traversals.getAll(ROWS, rows))).containsExactly("r", "p", "q");
    }

    @Test
    @DisplayName("puts the children of a shared key under the first row to carry it")
    void putsChildrenUnderTheFirstOfASharedKey() {
      Row first = new Row("k", Optional.empty(), "first");
      Row second = new Row("k", Optional.empty(), "second");
      List<Row> rows = List.of(Row.under("k", "c"), first, second);

      assertThat(Traversals.getAll(ROWS, rows))
          .extracting(Row::label)
          .containsExactly("first", "c", "second");
    }

    @Test
    @DisplayName("gives a shared key's children to its first row even when a later one is below it")
    void givesChildrenToTheFirstRowOfASharedKey() {
      List<Row> rows =
          List.of(
              new Row("k", Optional.empty(), "k1"),
              new Row("a", Optional.of("k"), "a"),
              new Row("k", Optional.of("a"), "k2"),
              new Row("b", Optional.of("a"), "b"),
              new Row("c", Optional.of("k"), "c"));

      assertThat(Traversals.getAll(ROWS, rows))
          .extracting(Row::label)
          .containsExactly("k1", "a", "k2", "b", "c");
    }

    @Test
    @DisplayName("rejects a key function that returns null")
    void rejectsAKeyThatReturnsNull() {
      Traversal<List<Row>, Row> nulls =
          TreeTraversals.<String, Row>rows(row -> null, Row::parentId);

      assertThatNullPointerException()
          .isThrownBy(() -> Traversals.getAll(nulls, SHUFFLED))
          .withMessage("key must not return null");
    }

    @Test
    @DisplayName("rejects a parent key function that returns null")
    void rejectsAParentKeyThatReturnsNull() {
      Traversal<List<Row>, Row> nulls = TreeTraversals.<String, Row>rows(Row::id, row -> null);

      assertThatNullPointerException()
          .isThrownBy(() -> Traversals.getAll(nulls, SHUFFLED))
          .withMessage("parentKey must not return null");
    }

    @Test
    @DisplayName("rejects a null row")
    void rejectsANullRow() {
      List<Row> holed = Arrays.asList(SHUFFLED.getFirst(), null);

      assertThatNullPointerException()
          .isThrownBy(() -> Traversals.getAll(ROWS, holed))
          .withMessage("rows must not contain null");
    }

    @Test
    @DisplayName("obeys the traversal laws over a forest")
    void obeysTheLawsOverAForest() {
      TraversalLaws.assertTraversalLaws(
          ROWS.andThen(LABEL), SHUFFLED, String::toUpperCase, label -> label + "!");
    }

    @Test
    @DisplayName("obeys the traversal laws over rows that hold a cycle")
    void obeysTheLawsOverACycle() {
      List<Row> rows =
          List.of(Row.under("q", "p"), Row.under("p", "q"), Row.root("a"), Row.under("a", "b"));

      TraversalLaws.assertTraversalLaws(
          ROWS.andThen(LABEL), rows, String::toUpperCase, label -> label + "!");
    }

    @Test
    @DisplayName("keeps identity and fusion for a plain modify that moves rows between parents")
    void keepsIdentityAndFusionWhenRowsMove() {
      Function<Row, Row> reparent = row -> new Row(row.id(), Optional.of("a"), row.label());
      Function<Row, Row> rekey = row -> new Row(row.id() + "'", row.parentId(), row.label());

      TraversalLaws.assertTraversalLaws(ROWS, SHUFFLED, reparent, rekey);
    }

    @Test
    @DisplayName("walks in a new order after a function moves a row to another parent")
    void walksInANewOrderAfterARowMoves() {
      List<Row> rows = List.of(Row.root("a"), Row.under("a", "b"), Row.under("a", "c"));

      List<Row> moved =
          Traversals.modify(ROWS, row -> row.id().equals("b") ? Row.under("c", "b") : row, rows);

      assertThat(ids(moved)).containsExactly("a", "b", "c");
      assertThat(ids(Traversals.getAll(ROWS, moved))).containsExactly("a", "c", "b");
    }

    @Test
    @DisplayName("builds every result separately under an applicative with several outcomes")
    void buildsEveryOutcomeSeparately() {
      List<Row> rows = List.of(Row.under("a", "b"), Row.root("a"));

      List<List<Row>> outcomes =
          ListKindHelper.LIST.narrow(
              ROWS.modifyF(
                  row ->
                      ListKindHelper.LIST.widen(
                          List.of(row, LABEL.modify(String::toUpperCase, row))),
                  rows,
                  ListMonad.INSTANCE));

      assertThat(outcomes)
          .extracting(outcome -> outcome.stream().map(Row::label).toList())
          .containsExactly(
              List.of("b", "a"), List.of("B", "a"), List.of("b", "A"), List.of("B", "A"));
    }

    @Test
    @DisplayName("visits fifty thousand rows that share one key and name it as their parent")
    void visitsManyRowsSharingAKeyTheyNameAsParent() {
      List<Row> rows =
          IntStream.range(0, 50_000)
              .mapToObj(i -> new Row("", Optional.of(""), String.valueOf(i)))
              .toList();

      List<Row> read = Traversals.getAll(ROWS, rows);

      assertThat(read).hasSize(50_000);
      assertThat(read.getFirst().label()).isEqualTo("0");
      assertThat(read.getLast().label()).isEqualTo("49999");
    }

    @Test
    @DisplayName("reads a list that has no random access")
    void readsALinkedList() {
      assertThat(ids(Traversals.getAll(ROWS, new LinkedList<>(SHUFFLED))))
          .containsExactly("a", "c", "f", "b", "d", "e");
    }

    @Test
    @DisplayName("walks a chain fifty thousand rows deep")
    void walksADeepChain() {
      List<Row> chain =
          IntStream.range(0, 50_000)
              .mapToObj(
                  i -> i == 0 ? Row.root("0") : Row.under(String.valueOf(i - 1), String.valueOf(i)))
              .toList()
              .reversed();

      List<Row> read = Traversals.getAll(ROWS, chain);

      assertThat(read).hasSize(50_000);
      assertThat(read.getFirst().id()).isEqualTo("0");
      assertThat(read.getLast().id()).isEqualTo("49999");
    }

    @Test
    @DisplayName("rejects a function that returns null")
    void rejectsAFunctionThatReturnsNull() {
      assertThatNullPointerException()
          .isThrownBy(() -> Traversals.modify(ROWS, row -> null, SHUFFLED))
          .withMessage("f must not return null");
    }

    @Test
    @DisplayName("rejects null functions")
    void rejectsNullFunctions() {
      assertThatNullPointerException()
          .isThrownBy(() -> TreeTraversals.<String, Row>rows(null, Row::parentId))
          .withMessage("key must not be null");
      assertThatNullPointerException()
          .isThrownBy(() -> TreeTraversals.<String, Row>rows(Row::id, null))
          .withMessage("parentKey must not be null");
    }
  }

  @Nested
  @DisplayName("rowsIndexed")
  class RowsIndexed {

    private static List<String> locatedRows(Row... rows) {
      return located(IndexedTraversals.toIndexedList(INDEXED_ROWS, List.of(rows)), Row::label);
    }

    @Test
    @DisplayName("gives each row its depth and its ancestors, depth-first")
    void givesEachRowItsTrail() {
      assertThat(
              located(IndexedTraversals.toIndexedList(INDEXED_ROWS, FlatRows.SHUFFLED), Row::label))
          .containsExactly(
              "a 0 []", "c 1 [a]", "f 2 [a, c]", "b 1 [a]", "d 2 [a, b]", "e 2 [a, b]");
    }

    @Test
    @DisplayName("is rows when its index is dropped, over a forest, a cycle and an empty list")
    void isRowsWithoutItsIndex() {
      Function<Row, Row> shout = row -> LABEL.modify(String::toUpperCase, row);
      List<Row> cycle =
          List.of(Row.under("q", "p"), Row.under("p", "q"), Row.root("a"), Row.under("p", "r"));

      assertReadsAndWritesAlike(INDEXED_ROWS.asTraversal(), ROWS, FlatRows.SHUFFLED, shout);
      assertReadsAndWritesAlike(INDEXED_ROWS.asTraversal(), ROWS, cycle, shout);
      assertReadsAndWritesAlike(INDEXED_ROWS.asTraversal(), ROWS, List.of(), shout);
    }

    @Test
    @DisplayName("gives the ancestors as they were, and writes each row back in place")
    void givesTheOriginalAncestorsAndWritesInPlace() {
      List<Row> paths =
          IndexedTraversals.imodify(
              INDEXED_ROWS.andThen(LABEL.asTraversal()),
              (trail, label) -> String.join("", ids(trail.ancestors())) + label,
              FlatRows.SHUFFLED);

      assertThat(paths)
          .extracting(Row::label)
          .containsExactly("acf", "abd", "ac", "abe", "a", "ab");
    }

    @Test
    @DisplayName("starts at depth zero a row whose parent is not in the list")
    void startsAnAbsentParentsRowAtZero() {
      assertThat(locatedRows(Row.under("b", "d"), Row.under("a", "b")))
          .containsExactly("b 0 []", "d 1 [b]");
    }

    @Test
    @DisplayName("starts at depth zero, with no ancestors, a row that no root reaches")
    void startsAnUnreachedRowAtZero() {
      assertThat(
              locatedRows(
                  Row.under("q", "p"),
                  Row.under("p", "q"),
                  Row.under("a", "b"),
                  Row.root("a"),
                  Row.under("p", "r")))
          .containsExactly("a 0 []", "b 1 [a]", "p 0 []", "q 1 [p]", "r 1 [p]");
      assertThat(locatedRows(Row.under("p", "r"), Row.under("q", "p"), Row.under("p", "q")))
          .as("a row hanging off the cycle, listed before it")
          .containsExactly("r 0 []", "p 0 []", "q 1 [p]");
      assertThat(locatedRows(Row.under("s", "s"), Row.under("s", "t")))
          .as("a row that is its own parent")
          .containsExactly("s 0 []", "t 1 [s]");
    }

    @Test
    @DisplayName("puts the children of a shared key under the first row to carry it")
    void putsChildrenUnderTheFirstOfASharedKey() {
      assertThat(
              locatedRows(
                  Row.under("k", "c"),
                  new Row("k", Optional.empty(), "first"),
                  new Row("k", Optional.empty(), "second")))
          .containsExactly("first 0 []", "c 1 [first]", "second 0 []");
    }

    @Test
    @DisplayName("obeys the traversal laws for functions that read the depth")
    void obeysTheLaws() {
      List<Row> cycle =
          List.of(Row.under("q", "p"), Row.under("p", "q"), Row.root("a"), Row.under("a", "b"));

      for (List<Row> rows : List.of(FlatRows.SHUFFLED, cycle)) {
        assertIndexedLaws(
            INDEXED_ROWS.andThen(LABEL.asTraversal()),
            rows,
            (trail, label) -> label + trail.depth(),
            (trail, label) -> trail.depth() + label);
      }
    }

    @Test
    @DisplayName("walks a chain fifty thousand rows deep")
    void walksADeepChain() {
      List<Row> chain =
          IntStream.range(0, 50_000)
              .mapToObj(
                  i -> i == 0 ? Row.root("0") : Row.under(String.valueOf(i - 1), String.valueOf(i)))
              .toList()
              .reversed();

      List<Row> numbered =
          IndexedTraversals.imodify(
              INDEXED_ROWS, (trail, row) -> LABEL.set("depth " + trail.depth(), row), chain);

      assertThat(numbered).hasSize(50_000);
      assertThat(numbered.getFirst().label()).isEqualTo("depth 49999");
      assertThat(numbered.getLast().label()).isEqualTo("depth 0");
    }

    @Test
    @DisplayName("rejects a function that returns null")
    void rejectsAFunctionThatReturnsNull() {
      assertThatNullPointerException()
          .isThrownBy(
              () -> IndexedTraversals.imodify(INDEXED_ROWS, (_, _) -> null, FlatRows.SHUFFLED))
          .withMessage("f must not return null");
    }

    @Test
    @DisplayName("rejects what rows rejects")
    void rejectsWhatRowsRejects() {
      List<Row> holed = Arrays.asList(Row.root("a"), null);

      assertThatNullPointerException()
          .isThrownBy(() -> TreeTraversals.<String, Row>rowsIndexed(null, Row::parentId))
          .withMessage("key must not be null");
      assertThatNullPointerException()
          .isThrownBy(() -> TreeTraversals.<String, Row>rowsIndexed(Row::id, null))
          .withMessage("parentKey must not be null");
      assertThatNullPointerException()
          .isThrownBy(() -> IndexedTraversals.getAll(INDEXED_ROWS, holed))
          .withMessage("rows must not contain null");
    }
  }

  /** Counts the elements it copies, so a quadratic join shows without timing it. */
  private static Semigroup<List<Integer>> copyCounting(AtomicLong copied) {
    return (first, second) -> {
      copied.addAndGet(first.size() + second.size());
      List<Integer> joined = new ArrayList<>(first);
      joined.addAll(second);
      return joined;
    };
  }

  /** A list monoid whose {@code combineAll} reads its elements twice, keeping each reading. */
  private static <A> Monoid<List<A>> readingTwice(List<List<A>> readings) {
    return new Monoid<>() {
      @Override
      public List<A> empty() {
        return List.of();
      }

      @Override
      public List<A> combine(List<A> first, List<A> second) {
        throw new AssertionError("a reachable fold combines through combineAll");
      }

      @Override
      public List<A> combineAll(Iterable<List<A>> elements) {
        for (int reading = 0; reading < 2; reading++) {
          List<A> read = new ArrayList<>();
          elements.forEach(read::addAll);
          readings.add(read);
        }
        return readings.getLast();
      }
    };
  }

  @Nested
  @DisplayName("reachable")
  class Reachable {

    private static final Map<String, List<String>> EXTENDS =
        Map.of("a", List.of("b", "c"), "b", List.of("d", "e"), "c", List.of("f"));

    private static List<String> childrenOf(String type) {
      return EXTENDS.getOrDefault(type, List.of());
    }

    private static final Fold<String, String> TYPES =
        TreeTraversals.reachable(Function.identity(), Reachable::childrenOf);

    @Test
    @DisplayName("reads the start node and everything the lookup reaches, parents first")
    void readsEverythingReachable() {
      assertThat(TYPES.getAll("a")).containsExactly("a", "b", "d", "e", "c", "f");
    }

    @Test
    @DisplayName("reads a node with no children on its own")
    void readsALeaf() {
      assertThat(TYPES.getAll("f")).containsExactly("f");
    }

    @Test
    @DisplayName("ends a walk where the lookup loops back")
    void endsAWalkAtALoop() {
      Map<String, List<String>> looped = Map.of("a", List.of("b"), "b", List.of("c", "a"));
      Fold<String, String> fold =
          TreeTraversals.reachable(
              Function.identity(), type -> looped.getOrDefault(type, List.of()));

      assertThat(fold.getAll("a")).containsExactly("a", "b", "c");
    }

    @Test
    @DisplayName("ends a walk where the lookup loops back, node as its own key")
    void endsAWalkAtALoopNodeAsKey() {
      Map<String, List<String>> looped = Map.of("a", List.of("b"), "b", List.of("c", "a"));
      Fold<String, String> fold =
          TreeTraversals.reachable(type -> looped.getOrDefault(type, List.of()));

      assertThat(fold.getAll("a")).containsExactly("a", "b", "c");
    }

    @Test
    @DisplayName("visits a node two parents share under the first")
    void visitsASharedNodeOnce() {
      Map<String, List<String>> diamond =
          Map.of("a", List.of("b", "c"), "b", List.of("d"), "c", List.of("d"));
      Fold<String, String> fold =
          TreeTraversals.reachable(
              Function.identity(), type -> diamond.getOrDefault(type, List.of()));

      assertThat(fold.getAll("a")).containsExactly("a", "b", "d", "c");
    }

    @Test
    @DisplayName("tells nodes apart by key and not by equality")
    void tellsNodesApartByKey() {
      Fold<Row, Row> fold =
          TreeTraversals.reachable(
              Row::id, row -> List.of(new Row(row.id(), Optional.empty(), "again")));

      assertThat(fold.getAll(Row.root("a"))).containsExactly(Row.root("a"));
    }

    @Test
    @DisplayName("visits only the start node at a depth of zero")
    void visitsOnlyTheStartAtDepthZero() {
      Fold<String, String> fold =
          TreeTraversals.reachable(Function.identity(), Reachable::childrenOf, 0);

      assertThat(fold.getAll("a")).containsExactly("a");
    }

    @Test
    @DisplayName("visits nodes up to the depth limit and does not look up their children")
    void stopsAtTheDepthLimit() {
      List<String> lookedUp = new ArrayList<>();
      Fold<String, String> fold =
          TreeTraversals.reachable(
              Function.identity(),
              type -> {
                lookedUp.add(type);
                return childrenOf(type);
              },
              1);

      assertThat(fold.getAll("a")).containsExactly("a", "b", "c");
      assertThat(lookedUp).containsExactly("a");
    }

    @Test
    @DisplayName("visits nodes up to the depth limit, node as its own key")
    void stopsAtTheDepthLimitNodeAsKey() {
      List<String> lookedUp = new ArrayList<>();
      Fold<String, String> fold =
          TreeTraversals.reachable(
              type -> {
                lookedUp.add(type);
                return childrenOf(type);
              },
              1);

      assertThat(fold.getAll("a")).containsExactly("a", "b", "c");
      assertThat(lookedUp).containsExactly("a");
    }

    @Test
    @DisplayName("does not call the lookup until the fold is run")
    void doesNotLookUpUntilRun() {
      List<String> lookedUp = new ArrayList<>();

      TreeTraversals.reachable(
          Function.identity(),
          (String type) -> {
            lookedUp.add(type);
            return List.<String>of();
          });

      assertThat(lookedUp).isEmpty();
    }

    @Test
    @DisplayName("stops looking up once a search has its answer")
    void stopsLookingUpOnceASearchHasItsAnswer() {
      List<String> lookedUp = new ArrayList<>();
      Fold<String, String> fold =
          TreeTraversals.reachable(
              Function.identity(),
              type -> {
                lookedUp.add(type);
                return childrenOf(type);
              });

      assertThat(fold.exists("d"::equals, "a")).isTrue();
      assertThat(lookedUp).containsExactly("a", "b");
    }

    @Test
    @DisplayName("takes a lookup that returns a set")
    void takesALookupThatReturnsASet() {
      Map<String, Set<String>> edges = Map.of("a", Set.of("b"));
      Fold<String, String> fold =
          TreeTraversals.reachable(Function.identity(), type -> edges.getOrDefault(type, Set.of()));

      assertThat(fold.getAll("a")).containsExactly("a", "b");
    }

    @Test
    @DisplayName("walks a chain a hundred thousand nodes deep")
    void walksADeepChain() {
      Fold<Integer, Integer> fold =
          TreeTraversals.reachable(
              Function.identity(), n -> n < 99_999 ? List.of(n + 1) : List.of());

      assertThat(fold.length(0)).isEqualTo(100_000);
    }

    @Test
    @DisplayName("combines through the monoid's combineAll, and never one node at a time")
    void combinesThroughCombineAll() {
      CountingListMonoid<String> counting = new CountingListMonoid<>();

      assertThat(TYPES.foldMap(counting, List::of, "a"))
          .containsExactly("a", "b", "d", "e", "c", "f");
      assertThat(counting.combineCalls()).isZero();
      assertThat(counting.combineAllCalls()).isOne();
    }

    @Test
    @DisplayName("copies failed effects a linear number of times in modifyF")
    void combinesFailuresInLinearTime() {
      int n = 5_000;
      AtomicLong copied = new AtomicLong();
      Fold<Integer, Integer> fold =
          TreeTraversals.reachable(i -> i < n - 1 ? List.of(i + 1) : List.of());

      var result =
          fold.modifyF(
              i -> ValidatedKindHelper.VALIDATED.widen(Validated.invalid(List.of(i))),
              0,
              ValidatedSelective.instance(copyCounting(copied)));

      assertThat(ValidatedKindHelper.VALIDATED.narrow(result).getError())
          .isEqualTo(IntStream.range(0, n).boxed().toList());
      assertThat(copied.get()).isLessThanOrEqualTo(25L * n);
    }

    @Test
    @DisplayName("builds an update over a long chain that applies without overflowing")
    void combinesUpdatesOverADeepChain() {
      Fold<Integer, Integer> fold =
          TreeTraversals.reachable(n -> n < 99_999 ? List.of(n + 1) : List.of());

      Update<Integer> update = fold.foldMap(Monoids.<Integer>update(), _ -> count -> count + 1, 0);

      assertThat(update.apply(0)).isEqualTo(100_000);
    }

    @Test
    @DisplayName("gives the same nodes to a combineAll that reads them twice")
    void readsTheSameNodesTwice() {
      List<List<String>> readings = new ArrayList<>();

      TYPES.foldMap(readingTwice(readings), List::of, "a");

      List<String> nodes = List.of("a", "b", "d", "e", "c", "f");
      assertThat(readings).containsExactly(nodes, nodes);
    }

    @Test
    @DisplayName("throws for a combineAll that reads past the last node")
    void throwsPastTheLastNode() {
      Monoid<Integer> greedy =
          new Monoid<>() {
            @Override
            public Integer empty() {
              return 0;
            }

            @Override
            public Integer combine(Integer first, Integer second) {
              return first + second;
            }

            @Override
            public Integer combineAll(Iterable<Integer> elements) {
              Iterator<Integer> read = elements.iterator();
              while (true) {
                read.next();
              }
            }
          };

      assertThatExceptionOfType(NoSuchElementException.class)
          .isThrownBy(() -> TYPES.foldMap(greedy, _ -> 1, "a"));
    }

    @Test
    @DisplayName("rejects a key function that returns null")
    void rejectsAKeyThatReturnsNull() {
      Fold<String, String> fold =
          TreeTraversals.<String, String>reachable(node -> null, node -> List.of());

      assertThatNullPointerException()
          .isThrownBy(() -> fold.getAll("a"))
          .withMessage("key must not return null");
    }

    @Test
    @DisplayName("rejects a lookup that returns null")
    void rejectsALookupThatReturnsNull() {
      Map<String, List<String>> edges = Map.of();
      Fold<String, String> fold = TreeTraversals.reachable(Function.identity(), edges::get);

      assertThatNullPointerException()
          .isThrownBy(() -> fold.getAll("a"))
          .withMessage("children must not return null");
    }

    @Test
    @DisplayName("rejects a lookup that returns a null child")
    void rejectsANullChild() {
      Fold<String, String> fold =
          TreeTraversals.reachable(Function.identity(), node -> Arrays.asList("b", null));

      assertThatNullPointerException()
          .isThrownBy(() -> fold.getAll("a"))
          .withMessage("children must not contain null");
    }

    @Test
    @DisplayName("rejects a negative depth")
    void rejectsANegativeDepth() {
      assertThatIllegalArgumentException()
          .isThrownBy(
              () -> TreeTraversals.reachable(Function.identity(), Reachable::childrenOf, -1))
          .withMessage("maxDepth must not be negative: -1");
    }

    @Test
    @DisplayName("rejects null functions")
    void rejectsNullFunctions() {
      assertThatNullPointerException()
          .isThrownBy(() -> TreeTraversals.<String, String>reachable(null, Reachable::childrenOf))
          .withMessage("key must not be null");
      assertThatNullPointerException()
          .isThrownBy(() -> TreeTraversals.<String, String>reachable(Function.identity(), null))
          .withMessage("children must not be null");
      assertThatNullPointerException()
          .isThrownBy(() -> TreeTraversals.<String>reachable(null))
          .withMessage("children must not be null");
    }
  }

  @Nested
  @DisplayName("reachableIndexed")
  class ReachableIndexed {

    private static final IndexedFold<Trail<String>, String, String> TYPES =
        TreeTraversals.reachableIndexed(Function.identity(), Reachable::childrenOf);

    private static IndexedFold<Trail<String>, String, String> over(
        Map<String, List<String>> edges) {
      return TreeTraversals.reachableIndexed(type -> edges.getOrDefault(type, List.of()));
    }

    private static List<String> locatedFrom(
        String start, IndexedFold<Trail<String>, String, String> fold) {
      return located(fold.toIndexedList(start), Function.identity());
    }

    @Test
    @DisplayName("gives each node its depth and its ancestors, parents first")
    void givesEachNodeItsTrail() {
      assertThat(locatedFrom("a", TYPES))
          .containsExactly(
              "a 0 []", "b 1 [a]", "d 2 [a, b]", "e 2 [a, b]", "c 1 [a]", "f 2 [a, c]");
    }

    @Test
    @DisplayName("is reachable when its index is dropped, in every overload")
    void isReachableWithoutItsIndex() {
      Function<String, String> key = Function.identity();

      assertThat(TYPES.asFold().getAll("a")).isEqualTo(Reachable.TYPES.getAll("a"));
      assertThat(TreeTraversals.reachableIndexed(Reachable::childrenOf).getAll("a"))
          .isEqualTo(TreeTraversals.reachable(Reachable::childrenOf).getAll("a"));
      assertThat(TreeTraversals.reachableIndexed(Reachable::childrenOf, 1).getAll("a"))
          .isEqualTo(TreeTraversals.reachable(Reachable::childrenOf, 1).getAll("a"));
      assertThat(TreeTraversals.reachableIndexed(key, Reachable::childrenOf, 1).getAll("a"))
          .isEqualTo(TreeTraversals.reachable(key, Reachable::childrenOf, 1).getAll("a"));
    }

    @Test
    @DisplayName("tells nodes apart by key and not by equality")
    void tellsNodesApartByKey() {
      IndexedFold<Trail<Row>, Row, Row> fold =
          TreeTraversals.reachableIndexed(
              Row::id, row -> List.of(new Row(row.id(), Optional.empty(), "again")));

      assertThat(fold.getAll(Row.root("a"))).containsExactly(Row.root("a"));
    }

    @Test
    @DisplayName("ends a walk where the lookup loops back")
    void endsAWalkAtALoop() {
      assertThat(locatedFrom("a", over(Map.of("a", List.of("b"), "b", List.of("a", "c")))))
          .containsExactly("a 0 []", "b 1 [a]", "c 2 [a, b]");
    }

    @Test
    @DisplayName("counts depth along the path it takes, where another is shorter")
    void countsDepthAlongThePathTaken() {
      assertThat(
              locatedFrom(
                  "a", over(Map.of("a", List.of("b", "d"), "b", List.of("c"), "c", List.of("d")))))
          .containsExactly("a 0 []", "b 1 [a]", "c 2 [a, b]", "d 3 [a, b, c]");
    }

    @Test
    @DisplayName("obeys the fold law: folding is folding the list of what it finds")
    void foldsAsItsListDoes() {
      BiFunction<Trail<String>, String, String> label = (trail, type) -> trail.depth() + type;

      assertThat(TYPES.<String>ifoldMap(Monoids.string(), label, "a"))
          .isEqualTo(
              TYPES.toIndexedList("a").stream()
                  .map(found -> label.apply(found.first(), found.second()))
                  .reduce("", String::concat))
          .isEqualTo("0a1b2d2e1c2f");
    }

    @Test
    @DisplayName("stops looking up once a search has its answer, and at the depth limit")
    void stopsLookingUp() {
      List<String> lookedUp = new ArrayList<>();
      Function<String, List<String>> lookup =
          type -> {
            lookedUp.add(type);
            return Reachable.childrenOf(type);
          };
      IndexedFold<Trail<String>, String, String> fold = TreeTraversals.reachableIndexed(lookup);

      assertThat(lookedUp).as("before the fold is run").isEmpty();
      assertThat(fold.findWithIndex((trail, _) -> trail.depth() == 2, "a"))
          .hasValueSatisfying(found -> assertThat(found.second()).isEqualTo("d"));
      assertThat(lookedUp).containsExactly("a", "b");

      lookedUp.clear();
      assertThat(TreeTraversals.reachableIndexed(lookup, 1).length("a")).isEqualTo(3);
      assertThat(lookedUp).containsExactly("a");
    }

    @Test
    @DisplayName("walks a chain a hundred thousand nodes deep")
    void walksADeepChain() {
      IndexedFold<Trail<Integer>, Integer, Integer> fold =
          TreeTraversals.reachableIndexed(n -> n < 99_999 ? List.of(n + 1) : List.of());

      assertThat(fold.findWithIndex((trail, _) -> trail.depth() == 99_999, 0))
          .hasValueSatisfying(found -> assertThat(found.first().ancestors()).hasSize(99_999));
    }

    @Test
    @DisplayName("combines through the monoid's combineAll, and never one node at a time")
    void combinesThroughCombineAll() {
      CountingListMonoid<Integer> counting = new CountingListMonoid<>();

      assertThat(TYPES.ifoldMap(counting, (trail, _) -> List.of(trail.depth()), "a"))
          .containsExactly(0, 1, 2, 2, 1, 2);
      assertThat(counting.combineCalls()).isZero();
      assertThat(counting.combineAllCalls()).isOne();
    }

    @Test
    @DisplayName("copies failed effects a linear number of times in imodifyF")
    void combinesFailuresInLinearTime() {
      int n = 5_000;
      AtomicLong copied = new AtomicLong();
      IndexedFold<Trail<Integer>, Integer, Integer> fold =
          TreeTraversals.reachableIndexed(i -> i < n - 1 ? List.of(i + 1) : List.of());

      var result =
          fold.imodifyF(
              (trail, _) ->
                  ValidatedKindHelper.VALIDATED.widen(Validated.invalid(List.of(trail.depth()))),
              0,
              ValidatedSelective.instance(copyCounting(copied)));

      assertThat(ValidatedKindHelper.VALIDATED.narrow(result).getError())
          .isEqualTo(IntStream.range(0, n).boxed().toList());
      assertThat(copied.get()).isLessThanOrEqualTo(25L * n);
    }

    @Test
    @DisplayName("builds an update over a long chain that applies without overflowing")
    void combinesUpdatesOverADeepChain() {
      IndexedFold<Trail<Integer>, Integer, Integer> fold =
          TreeTraversals.reachableIndexed(n -> n < 99_999 ? List.of(n + 1) : List.of());

      Update<Integer> update =
          fold.ifoldMap(Monoids.<Integer>update(), (_, _) -> count -> count + 1, 0);

      assertThat(update.apply(0)).isEqualTo(100_000);
    }

    @Test
    @DisplayName("gives the same nodes and trails to a combineAll that reads them twice")
    void readsTheSameTrailsTwice() {
      List<List<String>> readings = new ArrayList<>();

      TYPES.ifoldMap(
          readingTwice(readings),
          (trail, type) -> List.of(type + " " + trail.depth() + " " + trail.ancestors()),
          "a");

      List<String> located =
          List.of("a 0 []", "b 1 [a]", "d 2 [a, b]", "e 2 [a, b]", "c 1 [a]", "f 2 [a, c]");
      assertThat(readings).containsExactly(located, located);
    }

    @Test
    @DisplayName("rejects what reachable rejects")
    void rejectsWhatReachableRejects() {
      assertThatNullPointerException()
          .isThrownBy(
              () -> TreeTraversals.<String, String>reachableIndexed(null, Reachable::childrenOf))
          .withMessage("key must not be null");
      assertThatNullPointerException()
          .isThrownBy(() -> TreeTraversals.<String>reachableIndexed(null))
          .withMessage("children must not be null");
      assertThatIllegalArgumentException()
          .isThrownBy(() -> TreeTraversals.reachableIndexed(Reachable::childrenOf, -1))
          .withMessage("maxDepth must not be negative: -1");
      assertThatNullPointerException()
          .isThrownBy(() -> over(Map.of("a", Arrays.asList("b", null))).getAll("a"))
          .withMessage("children must not contain null");
    }
  }
}
