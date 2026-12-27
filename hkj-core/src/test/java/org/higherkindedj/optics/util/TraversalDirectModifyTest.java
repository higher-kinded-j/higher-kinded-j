// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.optics.util;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.lang.reflect.Method;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.function.Function;
import org.higherkindedj.hkt.Applicative;
import org.higherkindedj.hkt.Kind;
import org.higherkindedj.hkt.TypeArity;
import org.higherkindedj.hkt.WitnessArity;
import org.higherkindedj.hkt.id.Id;
import org.higherkindedj.hkt.id.IdKindHelper;
import org.higherkindedj.hkt.id.IdMonad;
import org.higherkindedj.optics.Affine;
import org.higherkindedj.optics.Fold;
import org.higherkindedj.optics.Iso;
import org.higherkindedj.optics.Lens;
import org.higherkindedj.optics.Prism;
import org.higherkindedj.optics.Traversal;
import org.higherkindedj.optics.laws.TraversalLaws;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

@DisplayName("Traversal direct modify - fast-path overrides, composites and parity with modifyF")
class TraversalDirectModifyTest {

  record Box<T>(T value) {}

  record Item(String name, int count) {}

  sealed interface Token permits TextToken, NumToken {}

  record TextToken(String text) implements Token {}

  record NumToken(int number) implements Token {}

  record Pair(String first, String second) {}

  private static <S, A> S modifyViaId(Traversal<S, A> traversal, Function<A, A> f, S source) {
    return IdKindHelper.ID
        .narrow(traversal.modifyF(a -> Id.of(f.apply(a)), source, IdMonad.instance()))
        .value();
  }

  /** A probe traversal whose modify works directly and whose modifyF throws AssertionError. */
  private static <A> Traversal<List<A>, A> directOnlyListProbe() {
    return new Traversal<>() {
      @Override
      public <F extends WitnessArity<TypeArity.Unary>> Kind<F, List<A>> modifyF(
          Function<A, Kind<F, A>> f, List<A> source, Applicative<F> applicative) {
        throw new AssertionError("Composite fell back to modifyF instead of calling direct modify");
      }

      @Override
      public List<A> modify(Function<A, A> f, List<A> source) {
        return source.stream().map(f).toList();
      }
    };
  }

  @Nested
  @DisplayName("Leaf overrides")
  class LeafOverrides {

    @Test
    @DisplayName("all seven leaves declare their own modify rather than inheriting the default")
    void leavesDeclareDirectModify() throws NoSuchMethodException {
      List<Traversal<?, ?>> leaves =
          List.of(
              Traversals.forList(),
              Traversals.forArray(),
              Traversals.forSet(),
              Traversals.forMapValues(),
              Traversals.filtered(_ -> true),
              Traversals.forOptional(),
              Traversals.forCollection());

      for (Traversal<?, ?> leaf : leaves) {
        Method modify = leaf.getClass().getMethod("modify", Function.class, Object.class);
        assertThat(modify.getDeclaringClass())
            .as("leaf %s should override Traversal.modify", leaf.getClass().getName())
            .isNotEqualTo(Traversal.class);
      }
    }
  }

  @Nested
  @DisplayName("Composite fast-path guards (all eleven composites)")
  class CompositeFastPathGuards {

    private final Lens<Item, String> itemName =
        Lens.of(Item::name, (item, name) -> new Item(name, item.count()));
    private final Prism<Token, String> textPrism =
        Prism.of(
            t -> t instanceof TextToken(String text) ? Optional.of(text) : Optional.empty(),
            TextToken::new);
    private final Affine<Box<Optional<String>>, String> optionalBoxAffine =
        Affine.of(
            Box::value, (box, s) -> box.value().isPresent() ? new Box<>(Optional.of(s)) : box);
    private final Iso<Box<String>, String> boxIso = Iso.of(Box::value, Box::new);

    @Test
    @DisplayName("Traversal.andThen(Traversal) stays on direct modify")
    void traversalAndThenTraversal() {
      Traversal<List<List<String>>, String> composed =
          TraversalDirectModifyTest.<List<String>>directOnlyListProbe()
              .andThen(directOnlyListProbe());

      List<List<String>> result =
          Traversals.modify(composed, String::toUpperCase, List.of(List.of("a"), List.of("b")));
      assertThat(result).containsExactly(List.of("A"), List.of("B"));
    }

    @Test
    @DisplayName("Traversal.andThen(Lens) stays on direct modify")
    void traversalAndThenLens() {
      Traversal<List<Item>, String> composed =
          TraversalDirectModifyTest.<Item>directOnlyListProbe().andThen(itemName);

      List<Item> result =
          Traversals.modify(composed, String::toUpperCase, List.of(new Item("a", 1)));
      assertThat(result).containsExactly(new Item("A", 1));
    }

    @Test
    @DisplayName("Traversal.andThen(Prism) stays on direct modify for matching and missed elements")
    void traversalAndThenPrism() {
      Traversal<List<Token>, String> composed =
          TraversalDirectModifyTest.<Token>directOnlyListProbe().andThen(textPrism);

      List<Token> result =
          Traversals.modify(
              composed, String::toUpperCase, List.of(new TextToken("hi"), new NumToken(3)));
      assertThat(result).containsExactly(new TextToken("HI"), new NumToken(3));
    }

    @Test
    @DisplayName("Traversal.andThen(Affine) stays on direct modify for present and absent elements")
    void traversalAndThenAffine() {
      Traversal<List<Box<Optional<String>>>, String> composed =
          TraversalDirectModifyTest.<Box<Optional<String>>>directOnlyListProbe()
              .andThen(optionalBoxAffine);

      List<Box<Optional<String>>> result =
          Traversals.modify(
              composed,
              String::toUpperCase,
              List.of(new Box<>(Optional.of("hi")), new Box<>(Optional.empty())));
      assertThat(result).containsExactly(new Box<>(Optional.of("HI")), new Box<>(Optional.empty()));
    }

    @Test
    @DisplayName("Traversal.andThen(Iso) stays on direct modify")
    void traversalAndThenIso() {
      Traversal<List<Box<String>>, String> composed =
          TraversalDirectModifyTest.<Box<String>>directOnlyListProbe().andThen(boxIso);

      List<Box<String>> result =
          Traversals.modify(composed, String::toUpperCase, List.of(new Box<>("a")));
      assertThat(result).containsExactly(new Box<>("A"));
    }

    @Test
    @DisplayName("Traversal.filtered stays on direct modify and keeps rejected object references")
    void traversalFiltered() {
      Traversal<List<Item>, Item> composed =
          TraversalDirectModifyTest.<Item>directOnlyListProbe().filtered(i -> i.count() > 1);
      Item rejected = new Item("skip", 1);
      Item accepted = new Item("keep", 2);

      List<Item> result =
          Traversals.modify(
              composed,
              i -> new Item(i.name().toUpperCase(), i.count()),
              List.of(rejected, accepted));
      assertThat(result).containsExactly(rejected, new Item("KEEP", 2));
      assertThat(result.get(0)).isSameAs(rejected);
    }

    @Test
    @DisplayName("Traversal.filterBy stays on direct modify and keeps rejected object references")
    void traversalFilterBy() {
      Fold<Item, Integer> countFold = Fold.of(item -> List.of(item.count()));
      Traversal<List<Item>, Item> composed =
          TraversalDirectModifyTest.<Item>directOnlyListProbe()
              .filterBy(countFold, count -> count > 1);
      Item rejected = new Item("skip", 1);
      Item accepted = new Item("keep", 2);

      List<Item> result =
          Traversals.modify(
              composed,
              i -> new Item(i.name().toUpperCase(), i.count()),
              List.of(rejected, accepted));
      assertThat(result).containsExactly(rejected, new Item("KEEP", 2));
      assertThat(result.get(0)).isSameAs(rejected);
    }

    @Test
    @DisplayName("Lens.andThen(Traversal) stays on direct modify")
    void lensAndThenTraversal() {
      Lens<Box<List<String>>, List<String>> boxList =
          Lens.of(Box::value, (_, list) -> new Box<>(list));
      Traversal<Box<List<String>>, String> composed = boxList.andThen(directOnlyListProbe());

      Box<List<String>> result =
          Traversals.modify(composed, String::toUpperCase, new Box<>(List.of("a", "b")));
      assertThat(result).isEqualTo(new Box<>(List.of("A", "B")));
    }

    @Test
    @DisplayName("Prism.andThen(Traversal) stays on direct modify on match and miss")
    void prismAndThenTraversal() {
      Prism<Optional<List<String>>, List<String>> someList = Prisms.some();
      Traversal<Optional<List<String>>, String> composed = someList.andThen(directOnlyListProbe());

      assertThat(Traversals.modify(composed, String::toUpperCase, Optional.of(List.of("a"))))
          .contains(List.of("A"));
      assertThat(Traversals.modify(composed, String::toUpperCase, Optional.empty())).isEmpty();
    }

    @Test
    @DisplayName("Affine.andThen(Traversal) stays on direct modify on present and absent")
    void affineAndThenTraversal() {
      Affine<Box<Optional<List<String>>>, List<String>> affine =
          Affine.of(
              Box::value,
              (box, list) -> box.value().isPresent() ? new Box<>(Optional.of(list)) : box);
      Traversal<Box<Optional<List<String>>>, String> composed =
          affine.andThen(directOnlyListProbe());

      assertThat(
              Traversals.modify(
                  composed, String::toUpperCase, new Box<>(Optional.of(List.of("a")))))
          .isEqualTo(new Box<>(Optional.of(List.of("A"))));
      Box<Optional<List<String>>> empty = new Box<>(Optional.empty());
      assertThat(Traversals.modify(composed, String::toUpperCase, empty)).isSameAs(empty);
    }

    @Test
    @DisplayName("Iso.andThen(Traversal) stays on direct modify")
    void isoAndThenTraversal() {
      Iso<Box<List<String>>, List<String>> boxListIso = Iso.of(Box::value, Box::new);
      Traversal<Box<List<String>>, String> composed = boxListIso.andThen(directOnlyListProbe());

      assertThat(Traversals.modify(composed, String::toUpperCase, new Box<>(List.of("a", "b"))))
          .isEqualTo(new Box<>(List.of("A", "B")));
    }
  }

  @Nested
  @DisplayName("Default Traversal.modify fallback (IdForTraversal)")
  class DefaultFallback {

    @Test
    @DisplayName("a modifyF-only traversal using of, map and ap works via the default modify")
    void modifyFOnlyTraversalUsesIdForTraversal() {
      // Uses map2 (which calls map and ap) and of for an empty sentinel
      Traversal<Pair, String> bothParts =
          new Traversal<>() {
            @Override
            public <F extends WitnessArity<TypeArity.Unary>> Kind<F, Pair> modifyF(
                Function<String, Kind<F, String>> f, Pair source, Applicative<F> app) {
              if (source.first().isEmpty() && source.second().isEmpty()) {
                return app.of(source);
              }
              return app.map2(f.apply(source.first()), f.apply(source.second()), Pair::new);
            }
          };

      assertThat(bothParts.modify(String::toUpperCase, new Pair("a", "b")))
          .isEqualTo(new Pair("A", "B"));
      assertThat(bothParts.modify(String::toUpperCase, new Pair("", "")))
          .isEqualTo(new Pair("", ""));
      TraversalLaws.assertTraversalLaws(
          bothParts, new Pair("a", "b"), String::toUpperCase, s -> s + "!");
    }
  }

  @Nested
  @DisplayName("Behaviour, null-result parity and laws for every direct leaf")
  class LeafBehaviourAndParity {

    @Test
    @DisplayName("forList preserves order, unmodifiability at every size, LinkedList and nulls")
    void forListBehaviour() {
      Traversal<List<@Nullable String>, @Nullable String> t = Traversals.forList();

      // Unmodifiable at sizes 0, 1, and >1
      for (List<@Nullable String> source :
          List.of(
              List.<@Nullable String>of(),
              List.<@Nullable String>of("one"),
              new LinkedList<>(Arrays.asList("a", null, "c")))) {
        List<String> order = new ArrayList<>();
        Function<@Nullable String, @Nullable String> fn =
            s -> {
              order.add(String.valueOf(s));
              return s == null ? "was-null" : ("c".equals(s) ? null : s.toUpperCase());
            };
        List<@Nullable String> direct = Traversals.modify(t, fn, source);
        List<@Nullable String> viaId =
            modifyViaId(
                t, s -> s == null ? "was-null" : ("c".equals(s) ? null : s.toUpperCase()), source);

        assertThat(direct).isEqualTo(viaId);
        assertThat(order).hasSize(source.size());
        assertThatThrownBy(() -> direct.add("x")).isInstanceOf(UnsupportedOperationException.class);
      }

      TraversalLaws.assertTraversalLaws(
          Traversals.forList(), List.of("a", "b"), String::toUpperCase, s -> s + "!");
    }

    @Test
    @DisplayName("a collection that grows or shrinks during the modify is mapped as it stood")
    void changingCollectionIsMappedAsItStood() {
      // f stands in for another thread: the queue's iterator would see what it adds or removes.
      Traversal<Collection<String>, String> t = Traversals.forCollection();
      Collection<String> growing = new ConcurrentLinkedQueue<>(List.of("a", "b", "c"));
      Collection<String> shrinking = new ConcurrentLinkedQueue<>(List.of("a", "b", "c"));

      assertThat(
              Traversals.modify(
                  t,
                  s -> {
                    growing.add("late");
                    return s.toUpperCase();
                  },
                  growing))
          .containsExactly("A", "B", "C");
      assertThat(
              Traversals.modify(
                  t,
                  s -> {
                    shrinking.remove("c");
                    return s.toUpperCase();
                  },
                  shrinking))
          .containsExactly("A", "B", "C");
    }

    @Test
    @DisplayName("forArray keeps component type, order and null results")
    void forArrayBehaviour() {
      Traversal<@Nullable String[], @Nullable String> t = Traversals.forArray();
      @Nullable String[] source = new String[] {"a", null, "c"};
      Function<@Nullable String, @Nullable String> fn =
          s -> s == null ? "filled" : ("c".equals(s) ? null : s.toUpperCase());

      @Nullable String[] direct = Traversals.modify(t, fn, source);
      @Nullable String[] viaId = modifyViaId(t, fn, source);

      assertThat(direct).containsExactly(viaId);
      assertThat(direct.getClass().getComponentType()).isEqualTo(String.class);
      assertThat(Traversals.modify(t, fn, new String[0])).isEmpty();
    }

    @Test
    @DisplayName("forSet keeps order, collapses duplicates, stays unmodifiable and permits nulls")
    void forSetBehaviour() {
      Traversal<Set<@Nullable String>, @Nullable String> t = Traversals.forSet();

      Set<@Nullable String> empty = Traversals.modify(t, s -> s, Set.of());
      assertThat(empty).isEmpty();
      assertThatThrownBy(() -> empty.add("x")).isInstanceOf(UnsupportedOperationException.class);

      Set<@Nullable String> source = new LinkedHashSet<>(Arrays.asList("A", "a", "B", null));
      Function<@Nullable String, @Nullable String> fn =
          s -> s == null ? null : ("B".equals(s) ? null : s.toLowerCase());

      Set<@Nullable String> direct = Traversals.modify(t, fn, source);
      Set<@Nullable String> viaId = modifyViaId(t, fn, source);

      assertThat(direct).containsExactlyElementsOf(viaId);
      assertThatThrownBy(() -> direct.add("x")).isInstanceOf(UnsupportedOperationException.class);

      TraversalLaws.assertTraversalLaws(
          Traversals.forSet(), Set.of("a", "b"), String::toUpperCase, s -> s + "!");
    }

    @Test
    @DisplayName(
        "forMapValues keeps order, IdentityHashMap handling, nulls and duplicate-key check")
    void forMapValuesBehaviour() {
      Traversal<Map<String, @Nullable String>, @Nullable String> t = Traversals.forMapValues();

      Map<String, @Nullable String> ordered = new LinkedHashMap<>();
      ordered.put("first", "a");
      ordered.put("second", null);
      ordered.put("third", "c");
      Function<@Nullable String, @Nullable String> fn =
          v -> v == null ? "filled" : ("c".equals(v) ? null : v.toUpperCase());

      Map<String, @Nullable String> direct = Traversals.modify(t, fn, ordered);
      Map<String, @Nullable String> viaId = modifyViaId(t, fn, ordered);
      assertThat(direct).isEqualTo(viaId);
      assertThat(new ArrayList<>(direct.keySet())).containsExactly("first", "second", "third");

      // IdentityHashMap preserves distinct equal keys
      IdentityHashMap<String, @Nullable String> identity = new IdentityHashMap<>();
      String k1 = new String("dup");
      String k2 = new String("dup");
      identity.put(k1, "one");
      identity.put(k2, "two");
      Map<String, @Nullable String> identityResult = Traversals.modify(t, fn, identity);
      assertThat(identityResult).isInstanceOf(IdentityHashMap.class).hasSize(2);

      // TreeMap with comparator finer than equals throws just as modifyF does
      TreeMap<String, @Nullable String> colliding =
          new TreeMap<>(Comparator.comparingInt(System::identityHashCode));
      colliding.put(k1, "one");
      colliding.put(k2, "two");
      assertThatThrownBy(() -> Traversals.modify(t, fn, colliding))
          .isInstanceOf(IllegalArgumentException.class);

      TraversalLaws.assertTraversalLaws(
          Traversals.forMapValues(),
          Map.of("k1", "a", "k2", "b"),
          String::toUpperCase,
          s -> s + "!");
    }

    @Test
    @DisplayName("Traversals.filtered keeps rejected reference and matches modifyF on null")
    void filteredLeafBehaviour() {
      Traversal<@Nullable String, @Nullable String> t =
          Traversals.filtered(s -> s != null && s.startsWith("a"));
      String rejected = "bob";

      assertThat(Traversals.modify(t, _ -> null, "alice")).isNull();
      assertThat(modifyViaId(t, _ -> null, "alice")).isNull();
      assertThat(Traversals.modify(t, String::toUpperCase, rejected)).isSameAs(rejected);

      TraversalLaws.assertTraversalLaws(t, "alice", s -> s + "!", s -> s + "?");
    }

    @Test
    @DisplayName("forOptional matches modifyF under Id for empty, present and null return")
    void forOptionalBehaviour() {
      Traversal<Optional<String>, String> t = Traversals.forOptional();

      assertThat(Traversals.modify(t, String::toUpperCase, Optional.empty())).isEmpty();
      assertThat(Traversals.modify(t, String::toUpperCase, Optional.of("hi"))).contains("HI");
      // When f returns null, OptionalTraverse wraps with Optional.ofNullable -> Optional.empty()
      assertThat(Traversals.modify(t, _ -> null, Optional.of("hi")))
          .isEqualTo(modifyViaId(t, _ -> null, Optional.of("hi")))
          .isEmpty();

      TraversalLaws.assertTraversalLaws(t, Optional.of("hi"), String::toUpperCase, s -> s + "!");
    }

    @Test
    @DisplayName(
        "forCollection preserves Set vs List shape, empty cases, unmodifiability and nulls")
    void forCollectionBehaviour() {
      Traversal<Collection<@Nullable String>, @Nullable String> t = Traversals.forCollection();
      Function<@Nullable String, @Nullable String> fn =
          s -> s == null ? "was-null" : ("drop".equals(s) ? null : s.toUpperCase());

      // Empty Set & empty List
      Collection<@Nullable String> emptySet = Traversals.modify(t, fn, Set.of());
      assertThat(emptySet).isInstanceOf(Set.class).isEmpty();
      Collection<@Nullable String> emptyList = Traversals.modify(t, fn, List.of());
      assertThat(emptyList).isInstanceOf(List.class).isEmpty();

      // Non-empty Set
      Set<@Nullable String> setSource = new LinkedHashSet<>(Arrays.asList("a", "drop", null));
      Collection<@Nullable String> setResult = Traversals.modify(t, fn, setSource);
      assertThat(setResult).isInstanceOf(Set.class).isEqualTo(modifyViaId(t, fn, setSource));

      // Non-empty List and non-Set/non-List Collection (ArrayDeque)
      Collection<@Nullable String> listSource = Arrays.asList("a", "drop", null);
      Collection<@Nullable String> listResult = Traversals.modify(t, fn, listSource);
      assertThat(listResult).isInstanceOf(List.class).isEqualTo(modifyViaId(t, fn, listSource));
      assertThatThrownBy(() -> listResult.add("x"))
          .isInstanceOf(UnsupportedOperationException.class);

      ArrayDeque<String> deque = new ArrayDeque<>(List.of("a", "b"));
      Collection<@Nullable String> dequeResult = Traversals.modify(t, fn, deque);
      assertThat(dequeResult).isInstanceOf(List.class).containsExactly("A", "B");

      TraversalLaws.assertTraversalLaws(
          Traversals.forCollection(), List.of("a", "b"), String::toUpperCase, s -> s + "!");
    }

    @Test
    @DisplayName(
        "Traversal.andThen(Prism) and andThen(Affine) match modifyF when build/set returns null")
    void prismAndAffineNullReturnParity() {
      Prism<@Nullable String, String> nullableBuildPrism =
          Prism.of(Optional::ofNullable, s -> "null-me".equals(s) ? null : s);
      Affine<@Nullable String, String> nullableSetAffine =
          Affine.of(Optional::ofNullable, (_, s) -> "null-me".equals(s) ? null : s);

      Traversal<List<@Nullable String>, String> viaPrism =
          Traversals.<@Nullable String>forList().andThen(nullableBuildPrism);
      Traversal<List<@Nullable String>, String> viaAffine =
          Traversals.<@Nullable String>forList().andThen(nullableSetAffine);

      List<@Nullable String> input = Arrays.asList("keep", "x");
      Function<String, String> toNullMe = s -> "x".equals(s) ? "null-me" : s.toUpperCase();

      assertThat(Traversals.modify(viaPrism, toNullMe, input))
          .isEqualTo(modifyViaId(viaPrism, toNullMe, input))
          .containsExactly("KEEP", null);
      assertThat(Traversals.modify(viaAffine, toNullMe, input))
          .isEqualTo(modifyViaId(viaAffine, toNullMe, input))
          .containsExactly("KEEP", null);
    }
  }
}
