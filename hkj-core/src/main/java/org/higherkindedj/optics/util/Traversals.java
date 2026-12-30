// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.optics.util;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import org.higherkindedj.hkt.Applicative;
import org.higherkindedj.hkt.Kind;
import org.higherkindedj.hkt.Selective;
import org.higherkindedj.hkt.TypeArity;
import org.higherkindedj.hkt.WitnessArity;
import org.higherkindedj.hkt.list.ListKind;
import org.higherkindedj.hkt.list.ListKindHelper;
import org.higherkindedj.hkt.list.ListTraverse;
import org.higherkindedj.hkt.optional.OptionalKind;
import org.higherkindedj.hkt.optional.OptionalKindHelper;
import org.higherkindedj.hkt.optional.OptionalTraverse;
import org.higherkindedj.hkt.state.State;
import org.higherkindedj.hkt.state.StateTuple;
import org.higherkindedj.hkt.trampoline.Trampoline;
import org.higherkindedj.hkt.tuple.Tuple2;
import org.higherkindedj.optics.Lens;
import org.higherkindedj.optics.Traversal;
import org.higherkindedj.optics.internal.MapEntries;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

/**
 * A final utility class providing static helper methods for working with {@link Traversal}s.
 *
 * @see ListTraversals
 * @see TreeTraversals
 */
@NullMarked
public final class Traversals {
  /** Private constructor to prevent instantiation. */
  private Traversals() {}

  /**
   * Modifies all targets of a {@link Traversal} using a pure, non-effectful function.
   *
   * <p>Delegates to {@link Traversal#modify(Function, Object)}, which runs directly on traversals
   * that override it and falls back to {@code modifyF} through an identity applicative on others.
   *
   * @param traversal The {@code Traversal} to use.
   * @param f A pure function to apply to each focused part.
   * @param source The source structure.
   * @param <S> The type of the source structure.
   * @param <A> The type of the focused parts.
   * @return A new, updated source structure.
   */
  public static <S extends @Nullable Object, A extends @Nullable Object> S modify(
      final Traversal<S, A> traversal, final Function<A, A> f, S source) {
    return traversal.modify(f, source);
  }

  /**
   * Extracts all targets of a {@link Traversal} from a source structure into a {@link List}.
   *
   * <p>This method reads the structure through {@link Traversal#asFold()}, which runs the traversal
   * in a constant applicative: it collects each focused part without rebuilding the source.
   *
   * @param traversal The {@code Traversal} to use.
   * @param source The source structure.
   * @param <S> The type of the source structure.
   * @param <A> The type of the focused parts.
   * @return A {@code List} containing all the focused parts, in the order they were traversed.
   */
  public static <S extends @Nullable Object, A extends @Nullable Object> List<A> getAll(
      final Traversal<S, A> traversal, final S source) {
    return traversal.asFold().getAll(source);
  }

  /**
   * Creates an affine {@code Traversal} that focuses on the value only if it matches the given
   * predicate.
   *
   * <p>This is a static combinator that creates a {@code Traversal<A, A>} which focuses on zero or
   * one element (the input itself). It acts as an identity for matching values and a no-op for
   * non-matching values.
   *
   * <p>This combinator is particularly useful when composed with other traversals to add filtering
   * at any point in the composition chain.
   *
   * <p>Example:
   *
   * <pre>{@code
   * // Create an affine traversal that only focuses on active users
   * Traversal<User, User> activeUserFilter = Traversals.filtered(User::isActive);
   *
   * // Compose with a list traversal
   * Traversal<List<User>, User> activeUsersInList =
   *     Traversals.<User>forList().andThen(activeUserFilter);
   *
   * // Alternative: use directly with andThen
   * Traversal<List<User>, String> activeUserNames =
   *     Traversals.<User>forList()
   *         .andThen(Traversals.filtered(User::isActive))
   *         .andThen(userNameLens.asTraversal());
   *
   * // Can also be used standalone
   * User user = ...;
   * User result = Traversals.modify(activeUserFilter, User::grantBonus, user);
   * // If user is active, returns user with bonus; otherwise returns user unchanged
   * }</pre>
   *
   * @param predicate The predicate to filter by
   * @param <A> The type of the value to filter
   * @return An affine {@code Traversal} that focuses on the value only if it matches
   */
  public static <A extends @Nullable Object> Traversal<A, A> filtered(
      final Predicate<? super A> predicate) {
    return new Traversal<>() {
      @Override
      public <F extends WitnessArity<TypeArity.Unary>> Kind<F, A> modifyF(
          final Function<A, Kind<F, A>> f, final A source, final Applicative<F> applicative) {
        return predicate.test(source) ? f.apply(source) : applicative.of(source);
      }

      @Override
      public A modify(final Function<A, A> f, final A source) {
        return predicate.test(source) ? f.apply(source) : source;
      }
    };
  }

  /**
   * Creates a {@code Traversal} that focuses on every element within a {@link List}.
   *
   * <p>This is a canonical traversal for the {@code List} data type, allowing an effectful function
   * to be applied to each of its elements.
   *
   * <p>The rebuilt list is a new unmodifiable list at every size, an empty source included, and it
   * is built in time linear in the list's length.
   *
   * @param <A> The element type of the list.
   * @return A {@code Traversal} for the elements of a list.
   */
  public static <A extends @Nullable Object> Traversal<List<A>, A> forList() {
    return new Traversal<>() {
      @Override
      public <F extends WitnessArity<TypeArity.Unary>> Kind<F, List<A>> modifyF(
          final Function<A, Kind<F, A>> f, final List<A> source, final Applicative<F> applicative) {
        Kind<F, Kind<ListKind.Witness, A>> traversed =
            ListTraverse.INSTANCE.traverse(applicative, f, ListKindHelper.LIST.widen(source));
        return applicative.map(ListKindHelper.LIST::narrow, traversed);
      }

      @Override
      public List<A> modify(final Function<A, A> f, final List<A> source) {
        return modifyToList(f, source);
      }
    };
  }

  /**
   * Creates a {@code Traversal} that focuses on a specific value within a {@code Map} by its key.
   *
   * <p>If the key exists in the map, the traversal focuses on its corresponding value. If the key
   * does not exist, or maps to {@code null}, the traversal focuses on zero elements, and any
   * modification will have no effect. A modified map is a new map in the source's iteration order.
   * The traversal keeps every key of the source, and throws an {@link IllegalArgumentException} for
   * a source it cannot, as {@link #traverseMapValues} describes.
   *
   * @param key The key to focus on in the map.
   * @param <K> The type of the map's keys.
   * @param <V> The type of the map's values.
   * @return A {@code Traversal} for a map value.
   */
  public static <K, V extends @Nullable Object> Traversal<Map<K, V>, V> forMap(final K key) {
    return new Traversal<>() {
      @Override
      public <F extends WitnessArity<TypeArity.Unary>> Kind<F, Map<K, V>> modifyF(
          Function<V, Kind<F, V>> f, Map<K, V> source, Applicative<F> applicative) {
        V currentValue = source.get(key);
        if (currentValue == null) {
          // If the key doesn't exist, do nothing.
          return applicative.of(source);
        }

        // Apply the function to the existing value to get the new value in context.
        Kind<F, V> newValueF = f.apply(currentValue);

        // Map the result back into the map structure.
        return applicative.map(
            newValue -> {
              // Copy the map in the source's iteration order, leaving the source untouched.
              Map<K, V> newMap = MapEntries.mutableCopy(source);
              newMap.put(key, newValue);
              return newMap;
            },
            newValueF);
      }
    };
  }

  /**
   * Creates a {@code Traversal} that focuses on the value within an {@link Optional}.
   *
   * <p>This is an affine traversal with 0-1 cardinality. If the optional is empty, the traversal
   * focuses on zero elements and modifications have no effect. If the optional contains a value,
   * the traversal focuses on that single value.
   *
   * <p>This traversal is particularly useful for composing with other traversals to handle optional
   * nested structures.
   *
   * <p>Example:
   *
   * <pre>{@code
   * // Modify the value inside an optional
   * Traversal<Optional<String>, String> optTraversal = Traversals.forOptional();
   * Optional<String> result = Traversals.modify(
   *     optTraversal,
   *     String::toUpperCase,
   *     Optional.of("hello")
   * );
   * // result = Optional.of("HELLO")
   *
   * // Compose with other traversals
   * Traversal<List<Optional<User>>, User> userTraversal =
   *     Traversals.<Optional<User>>forList()
   *         .andThen(Traversals.forOptional());
   * }</pre>
   *
   * @param <A> The type of the value potentially contained in the optional.
   * @return A {@code Traversal} for optional values.
   */
  public static <A> Traversal<Optional<A>, A> forOptional() {
    return new Traversal<>() {
      @Override
      public <F extends WitnessArity<TypeArity.Unary>> Kind<F, Optional<A>> modifyF(
          final Function<A, Kind<F, A>> f,
          final Optional<A> source,
          final Applicative<F> applicative) {
        return traverseOptional(source, f, applicative);
      }

      @Override
      public Optional<A> modify(final Function<A, A> f, final Optional<A> source) {
        return source.isPresent() ? Optional.ofNullable(f.apply(source.get())) : Optional.empty();
      }
    };
  }

  /**
   * Creates a {@code Traversal} for all elements of a {@link Set}.
   *
   * <p>This is a canonical traversal for the {@code Set} data type, allowing an effectful function
   * to be applied to each of its elements. The resulting set preserves the uniqueness property of
   * sets; if the modification function produces duplicate values, only one will be retained.
   *
   * <p>The traversal preserves the source's iteration order and hands back an unmodifiable set,
   * though the final set may have a different order if duplicates are produced. A null element is
   * carried through rather than rejected.
   *
   * <p>Example:
   *
   * <pre>{@code
   * // Modify all elements in a set
   * Traversal<Set<String>, String> setTraversal = Traversals.forSet();
   * Set<String> names = Set.of("alice", "bob", "charlie");
   * Set<String> upper = Traversals.modify(setTraversal, String::toUpperCase, names);
   * // upper = Set.of("ALICE", "BOB", "CHARLIE")
   *
   * // Get all elements
   * List<String> allNames = Traversals.getAll(setTraversal, names);
   * // allNames = ["alice", "bob", "charlie"] (order may vary)
   * }</pre>
   *
   * @param <A> The element type of the set.
   * @return A {@code Traversal} for the elements of a set.
   */
  public static <A extends @Nullable Object> Traversal<Set<A>, A> forSet() {
    return new Traversal<>() {
      @Override
      public <F extends WitnessArity<TypeArity.Unary>> Kind<F, Set<A>> modifyF(
          final Function<A, Kind<F, A>> f, final Set<A> source, final Applicative<F> applicative) {
        return traverseSet(source, f, applicative);
      }

      @Override
      public Set<A> modify(final Function<A, A> f, final Set<A> source) {
        return modifyToSet(f, source);
      }
    };
  }

  /**
   * Maps a collection's elements into a fresh unmodifiable list that permits null elements. {@link
   * Collection#toArray()} reads the source in one step, so one that another thread changes is
   * mapped as it stood, and a {@link java.util.LinkedList} takes linear time.
   */
  private static <A extends @Nullable Object> List<A> modifyToList(
      final Function<A, A> f, final Collection<A> source) {
    @SuppressWarnings("unchecked") // holds the source's elements, then f's results
    A[] array = (A[]) source.toArray();
    for (int i = 0; i < array.length; i++) {
      array[i] = f.apply(array[i]);
    }
    return Collections.unmodifiableList(Arrays.asList(array));
  }

  /**
   * Maps a collection's elements into a fresh unmodifiable set in iteration order, permitting null
   * elements and collapsing duplicates.
   */
  private static <A extends @Nullable Object> Set<A> modifyToSet(
      final Function<A, A> f, final Collection<A> source) {
    if (source.isEmpty()) {
      return Collections.emptySet();
    }
    Set<A> result = LinkedHashSet.newLinkedHashSet(source.size());
    for (A a : source) {
      result.add(f.apply(a));
    }
    return Collections.unmodifiableSet(result);
  }

  /**
   * The set every traversal in this class rebuilds into: iteration order preserved, nulls carried
   * through, and unmodifiable, as the list {@link #traverseList} hands back is.
   */
  private static <A extends @Nullable Object> Set<A> toUnmodifiableSet(final List<A> elements) {
    return Collections.unmodifiableSet(new LinkedHashSet<>(elements));
  }

  /**
   * Creates a {@code Traversal} for all elements of a {@link Collection}.
   *
   * <p>A {@code Collection} names no more than "holds elements", so the traversal rebuilds the
   * shape it was handed rather than settling on one: a {@link Set} source comes back an
   * unmodifiable set that keeps the source's iteration order, and every other source comes back the
   * {@link List} the traversal collects into. Rebuilding a set as a list would let a modification
   * that maps two elements onto the same value leave duplicates in a collection that had none, and
   * the identity modification would no longer return an equal collection.
   *
   * <p>Two limits follow from a {@code Collection} being all the declaration says. A {@link
   * java.util.SortedSet} source keeps its elements but not its ordering contract — it comes back a
   * plain set ordered by traversal order, so a comparator it carried is gone. And a source that is
   * neither a {@code List} nor a {@code Set} — an {@link java.util.ArrayDeque}, a {@link
   * java.util.PriorityQueue} — comes back a {@code List}, so the identity modification does not
   * return an <em>equal</em> collection: those types inherit identity {@code equals}, and no
   * rebuild could satisfy it. Declare the component as the {@code List} or {@code Set} it really is
   * if that matters.
   *
   * <p>Example:
   *
   * <pre>{@code
   * Traversal<Collection<String>, String> traversal = Traversals.forCollection();
   *
   * Collection<String> fromASet = Set.of("alice", "bob");
   * Traversals.modify(traversal, String::toUpperCase, fromASet);
   * // a LinkedHashSet holding ALICE and BOB
   *
   * Collection<String> fromAList = List.of("alice", "alice");
   * Traversals.modify(traversal, String::toUpperCase, fromAList);
   * // a List holding ALICE twice
   * }</pre>
   *
   * @param <A> The element type of the collection.
   * @return A {@code Traversal} for the elements of a collection.
   * @since 0.4.10
   */
  public static <A extends @Nullable Object> Traversal<Collection<A>, A> forCollection() {
    return new Traversal<>() {
      @Override
      public <F extends WitnessArity<TypeArity.Unary>> Kind<F, Collection<A>> modifyF(
          final Function<A, Kind<F, A>> f,
          final Collection<A> source,
          final Applicative<F> applicative) {
        return traverseCollection(source, f, applicative);
      }

      @Override
      public Collection<A> modify(final Function<A, A> f, final Collection<A> source) {
        if (source instanceof Set<?>) {
          return modifyToSet(f, source);
        }
        return source.isEmpty() ? List.of() : modifyToList(f, source);
      }
    };
  }

  /**
   * Creates a {@code Traversal} for any {@link Iterable} container type, given a function that
   * reconstructs the container from a {@link List} of elements.
   *
   * <p>This is useful for third-party collection types (e.g., Eclipse Collections {@code
   * ImmutableList}, Vavr {@code List}) that are {@code Iterable} but not {@code java.util.List}.
   * The traversal converts the container to a list, applies the effectful function via {@link
   * #traverseList}, then reconstructs the container using the provided collector.
   *
   * <pre>{@code
   * // Eclipse Collections ImmutableList traversal
   * Traversal<ImmutableList<String>, String> ecTraversal =
   *     Traversals.forIterableCollecting(list -> Lists.immutable.ofAll(list));
   * }</pre>
   *
   * <p>The collector sees the new elements alone. A container that carries more than its elements,
   * such as a sorted set's comparator, is rebuilt with {@link #forIterableRebuilding}, which also
   * hands over the source.
   *
   * @param collector A function that converts a {@code List<A>} back into the container type {@code
   *     C}.
   * @param <C> The container type, which must be {@code Iterable<A>}.
   * @param <A> The element type.
   * @return A {@code Traversal} for the elements of the container.
   */
  public static <C extends Iterable<A>, A extends @Nullable Object>
      Traversal<C, A> forIterableCollecting(final Function<List<A>, C> collector) {
    return forIterableRebuilding((source, list) -> collector.apply(list));
  }

  /**
   * Creates a {@code Traversal} for any {@link Iterable} container type, given a function that
   * rebuilds the container from the source and a {@link List} of the new elements.
   *
   * <p>{@link #forIterableCollecting} rebuilds from the elements alone, which loses whatever else
   * the source carries. A sorted set's comparator is the usual case: rebuilt from its elements, the
   * set falls back to natural order, and fails for an element that has none. Here the rebuild
   * receives the source too, so it can carry the comparator over. The elements arrive in the
   * source's iteration order.
   *
   * <p>The rebuild builds a new container and leaves the source as it was: it reads from the source
   * only what the elements do not carry, such as its comparator. The list it is handed is
   * unmodifiable. It runs when the effect runs, which for a deferred effect such as {@code IO} is
   * after this traversal returns, and runs again each time the effect is run.
   *
   * <pre>{@code
   * // Eclipse Collections MutableSortedSet, keeping its comparator
   * Traversal<MutableSortedSet<String>, String> sorted =
   *     Traversals.forIterableRebuilding(
   *         (source, list) -> SortedSets.mutable.ofAll(source.comparator(), list));
   * }</pre>
   *
   * @param rebuild A function that builds the container type {@code C} from the source and the new
   *     elements.
   * @param <C> The container type, which must be {@code Iterable<A>}.
   * @param <A> The element type.
   * @return A {@code Traversal} for the elements of the container.
   * @since 0.6.0
   */
  public static <C extends Iterable<A>, A extends @Nullable Object>
      Traversal<C, A> forIterableRebuilding(final BiFunction<C, List<A>, C> rebuild) {
    return new Traversal<>() {
      @Override
      public <F extends WitnessArity<TypeArity.Unary>> Kind<F, C> modifyF(
          final Function<A, Kind<F, A>> f, final C source, final Applicative<F> applicative) {
        final List<A> list = new ArrayList<>();
        source.forEach(list::add);
        Kind<F, List<A>> traversed = traverseList(list, f, applicative);
        return applicative.map(elements -> rebuild.apply(source, elements), traversed);
      }
    };
  }

  /**
   * Creates a {@code Traversal} for all elements of an array.
   *
   * <p>This is a canonical traversal for array types, allowing an effectful function to be applied
   * to each element. The resulting array is a new array of the source's component type, with the
   * same length as the source array, built in time linear in that length.
   *
   * <p>Example:
   *
   * <pre>{@code
   * // Modify all elements in an array
   * Traversal<String[], String> arrayTraversal = Traversals.forArray();
   * String[] names = {"alice", "bob", "charlie"};
   * String[] upper = Traversals.modify(arrayTraversal, String::toUpperCase, names);
   * // upper = ["ALICE", "BOB", "CHARLIE"]
   *
   * // Get all elements
   * List<String> allNames = Traversals.getAll(arrayTraversal, names);
   * // allNames = ["alice", "bob", "charlie"]
   * }</pre>
   *
   * @param <A> The element type of the array.
   * @return A {@code Traversal} for the elements of an array.
   */
  public static <A extends @Nullable Object> Traversal<A[], A> forArray() {
    return new Traversal<>() {
      @Override
      public <F extends WitnessArity<TypeArity.Unary>> Kind<F, A[]> modifyF(
          final Function<A, Kind<F, A>> f, final A[] source, final Applicative<F> applicative) {
        // Traverse to a list, then fill a copy of the source, which has its component type
        Kind<F, List<A>> listResult = traverseArray(source, f, applicative);
        return applicative.map(list -> list.toArray(source.clone()), listResult);
      }

      @Override
      public A[] modify(final Function<A, A> f, final A[] source) {
        A[] result = source.clone();
        for (int i = 0; i < result.length; i++) {
          result[i] = f.apply(result[i]);
        }
        return result;
      }
    };
  }

  /**
   * Creates a {@code Traversal} that focuses on all values within a {@link Map}, preserving the
   * keys.
   *
   * <p>This traversal applies an effectful function to each value in the map while keeping all keys
   * unchanged. The order of traversal follows the map's iteration order, and the rebuilt map keeps
   * that order. The traversal keeps every key of the source, and throws an {@link
   * IllegalArgumentException} for a source it cannot, as {@link #traverseMapValues} describes.
   *
   * <p>This is distinct from {@link #forMap(Object)} which focuses on a single key-value pair. This
   * traversal focuses on all values simultaneously.
   *
   * <p>Example:
   *
   * <pre>{@code
   * // Modify all values in a map
   * Map<String, Integer> ages = Map.of("Alice", 25, "Bob", 30);
   * Traversal<Map<String, Integer>, Integer> allValues = Traversals.forMapValues();
   *
   * Map<String, Integer> incremented = Traversals.modify(
   *     allValues,
   *     age -> age + 1,
   *     ages
   * );
   * // incremented = Map.of("Alice", 26, "Bob", 31)
   *
   * // Get all values
   * List<Integer> values = Traversals.getAll(allValues, ages);
   * // values = [25, 30] (order depends on map iteration order)
   * }</pre>
   *
   * @param <K> The type of the map's keys.
   * @param <V> The type of the map's values.
   * @return A {@code Traversal} for all map values.
   */
  public static <K, V extends @Nullable Object> Traversal<Map<K, V>, V> forMapValues() {
    return new Traversal<>() {
      @Override
      public <F extends WitnessArity<TypeArity.Unary>> Kind<F, Map<K, V>> modifyF(
          final Function<V, Kind<F, V>> f,
          final Map<K, V> source,
          final Applicative<F> applicative) {
        return traverseMapValues(source, f, applicative);
      }

      @Override
      public Map<K, V> modify(final Function<V, V> f, final Map<K, V> source) {
        Map<K, V> result = MapEntries.mutableCopy(source);
        result.replaceAll((_, value) -> f.apply(value));
        return result;
      }
    };
  }

  /**
   * Creates a {@code Traversal} that focuses on every value of an arbitrary map-shaped container,
   * reconstructing it via the provided collector.
   *
   * <p>The traversal exposes the source as a {@code java.util.Map} via {@code view}, applies the
   * effectful function to each value while keeping the keys unchanged, then hands the rebuilt JDK
   * map to {@code rebuild} to produce a fresh instance of the container type {@code M}. The rebuilt
   * map is in the source's iteration order. The traversal keeps every key of the view, and throws
   * an {@link IllegalArgumentException} for a view it cannot, as {@link #traverseMapValues}
   * describes.
   *
   * <p>Use this overload for map types that do <em>not</em> implement {@link Map} — for example
   * Eclipse Collections {@code ImmutableMap} or Vavr {@code io.vavr.collection.Map}. For types that
   * already extend {@link Map} (PCollections {@code PMap}, Guava {@code ImmutableMap}, …) prefer
   * the single-argument {@link #forMapValuesCollecting(Function)}.
   *
   * <pre>{@code
   * // Vavr HashMap
   * Traversal<io.vavr.collection.HashMap<String, Integer>, Integer> vavrValues =
   *     Traversals.forMapValuesCollecting(
   *         io.vavr.collection.HashMap::toJavaMap, io.vavr.collection.HashMap::ofAll);
   * }</pre>
   *
   * @param view A function exposing the map-shaped container as a {@code java.util.Map}.
   * @param rebuild A function that converts a {@code Map} back into the container type {@code M}.
   * @param <M> The map-shaped container type.
   * @param <K> The type of the map's keys.
   * @param <V> The type of the map's values.
   * @return A {@code Traversal} for all values of the container.
   */
  public static <M, K, V extends @Nullable Object> Traversal<M, V> forMapValuesCollecting(
      final Function<M, Map<K, V>> view, final Function<Map<K, V>, M> rebuild) {
    return new Traversal<>() {
      @Override
      public <F extends WitnessArity<TypeArity.Unary>> Kind<F, M> modifyF(
          final Function<V, Kind<F, V>> f, final M source, final Applicative<F> applicative) {
        final Kind<F, Map<K, V>> traversed = traverseMapValues(view.apply(source), f, applicative);
        return applicative.map(rebuild, traversed);
      }
    };
  }

  /**
   * Creates a {@code Traversal} that focuses on every value of a {@link Map}-implementing
   * container, reconstructing it via the provided collector. Companion to {@link
   * #forIterableCollecting} for non-{@code Iterable} containers.
   *
   * <p>The traversal applies the effectful function to each value of {@code source} while keeping
   * the keys unchanged, then hands the rebuilt JDK map to {@code collector} to produce a fresh
   * instance of {@code M}. The rebuilt map is in the source's iteration order, so a collector such
   * as {@code LinkedHashMap::new} keeps that order. The traversal keeps every key of the source,
   * and throws an {@link IllegalArgumentException} for a source it cannot, as {@link
   * #traverseMapValues} describes. The bound {@code M extends Map} keeps the helper applicable to
   * any persistent or specialised map whose interface inherits from {@link Map}: PCollections
   * {@code PMap} / {@code PSortedMap}, Guava {@code ImmutableMap}, Apache Commons map decorators,
   * etc. For map types that are not {@code java.util.Map}s, use {@link
   * #forMapValuesCollecting(Function, Function)}.
   *
   * <pre>{@code
   * // PCollections HashTreePMap
   * Traversal<PMap<String, Integer>, Integer> pmapValues =
   *     Traversals.forMapValuesCollecting(HashTreePMap::from);
   *
   * // Guava ImmutableMap
   * Traversal<ImmutableMap<String, Integer>, Integer> guavaValues =
   *     Traversals.forMapValuesCollecting(ImmutableMap::copyOf);
   * }</pre>
   *
   * <p>The collector sees the new map alone. A map that carries more than its entries, such as a
   * sorted map's comparator, is rebuilt with {@link #forMapValuesRebuilding}, which also hands over
   * the source.
   *
   * @param collector A function that converts a {@code Map} back into the map type {@code M}.
   * @param <M> The map type, which must be {@code Map<K, V>}.
   * @param <K> The type of the map's keys.
   * @param <V> The type of the map's values.
   * @return A {@code Traversal} for all values of the map.
   */
  public static <M extends Map<K, V>, K, V extends @Nullable Object>
      Traversal<M, V> forMapValuesCollecting(final Function<Map<K, V>, M> collector) {
    return forMapValuesRebuilding((source, map) -> collector.apply(map));
  }

  /**
   * Creates a {@code Traversal} that focuses on every value of a {@link Map}-implementing
   * container, given a function that rebuilds the container from the source and a {@code
   * java.util.Map} of the new entries. Companion to {@link #forIterableRebuilding} for non-{@code
   * Iterable} containers.
   *
   * <p>{@link #forMapValuesCollecting(Function)} rebuilds from the new map alone, which loses
   * whatever else the source carries. A sorted map's comparator is the usual case: rebuilt from its
   * entries, the map falls back to the keys' natural order, and fails for a key that has none. Here
   * the rebuild receives the source too, so it can carry the comparator over. The keys are those of
   * the source, unchanged, and the map handed over is in the source's iteration order. The
   * traversal keeps every key of the source, and throws an {@link IllegalArgumentException} for a
   * source it cannot, as {@link #traverseMapValues} describes.
   *
   * <p>The rebuild builds a new map and leaves the source as it was: it reads from the source only
   * what the entries do not carry, such as its comparator. It runs when the effect runs, which for
   * a deferred effect such as {@code IO} is after this traversal returns, and runs again each time
   * the effect is run.
   *
   * <pre>{@code
   * // PCollections PSortedMap, keeping its comparator
   * Traversal<PSortedMap<String, Integer>, Integer> sortedValues =
   *     Traversals.forMapValuesRebuilding(
   *         (source, map) -> TreePMap.from(source.comparator(), map));
   * }</pre>
   *
   * @param rebuild A function that builds the map type {@code M} from the source and the new
   *     entries.
   * @param <M> The map type, which must be {@code Map<K, V>}.
   * @param <K> The type of the map's keys.
   * @param <V> The type of the map's values.
   * @return A {@code Traversal} for all values of the map.
   * @since 0.6.0
   */
  public static <M extends Map<K, V>, K, V extends @Nullable Object>
      Traversal<M, V> forMapValuesRebuilding(final BiFunction<M, Map<K, V>, M> rebuild) {
    return new Traversal<>() {
      @Override
      public <F extends WitnessArity<TypeArity.Unary>> Kind<F, M> modifyF(
          final Function<V, Kind<F, V>> f, final M source, final Applicative<F> applicative) {
        final Kind<F, Map<K, V>> traversed = traverseMapValues(source, f, applicative);
        return applicative.map(entries -> rebuild.apply(source, entries), traversed);
      }
    };
  }

  /**
   * Applies an effectful function to each element of a {@link List} and collects the results in a
   * single effect.
   *
   * <p>This is a direct application of the {@code traverse} operation for {@code List}, provided
   * here as a static helper for convenience. It "flips" a {@code List<A>} and a function {@code A
   * -> F<B>} into a single {@code F<List<B>>}.
   *
   * <p>{@code f} runs on the elements in order. Under an applicative whose {@link
   * Applicative#map2Lazy} stops at a failure, such as {@code Either}'s or {@code Maybe}'s, it does
   * not run on the elements after the first one that fails. Under any other, such as {@code
   * Validated}'s or a transformer's, it runs on every element.
   *
   * <p>The collected list is unmodifiable: an optic modify hands back a new structure, not a
   * mutable view of one. {@link #traverseSet} and {@link #traverseCollection} build on this
   * guarantee.
   *
   * @param list The source list to traverse.
   * @param f The effectful function to apply to each element.
   * @param applicative The {@code Applicative} instance for the effect {@code F}.
   * @param <F> The higher-kinded type witness of the applicative effect.
   * @param <A> The element type of the source list.
   * @param <B> The element type of the resulting list.
   * @return A {@code Kind<F, List<B>>}, representing the collected results within the applicative
   *     context.
   */
  public static <
          F extends WitnessArity<TypeArity.Unary>,
          A extends @Nullable Object,
          B extends @Nullable Object>
      Kind<F, List<B>> traverseList(
          final List<? extends A> list,
          final Function<? super A, ? extends Kind<F, ? extends B>> f,
          final Applicative<F> applicative) {

    final Kind<F, Kind<ListKind.Witness, B>> traversed =
        ListTraverse.INSTANCE.traverse(applicative, f, ListKindHelper.LIST.widen(list));
    return applicative.map(ListKindHelper.LIST::narrow, traversed);
  }

  /**
   * Applies an effectful function to the value in an {@link Optional} if present, collecting the
   * result in a single effect.
   *
   * <p>This is a direct application of the {@code traverse} operation for {@code Optional},
   * provided here as a static helper for convenience. It "flips" an {@code Optional<A>} and a
   * function {@code A -> F<B>} into a single {@code F<Optional<B>>}.
   *
   * <p>If the optional is empty, the result is {@code applicative.of(Optional.empty())}. If the
   * optional contains a value, the function is applied to produce {@code F<B>}, which is then
   * mapped to {@code F<Optional<B>>}.
   *
   * @param optional The source optional to traverse.
   * @param f The effectful function to apply to the value if present.
   * @param applicative The {@code Applicative} instance for the effect {@code F}.
   * @param <F> The higher-kinded type witness of the applicative effect.
   * @param <A> The element type of the source optional.
   * @param <B> The element type of the resulting optional.
   * @return A {@code Kind<F, Optional<B>>}, representing the result within the applicative context.
   */
  public static <F extends WitnessArity<TypeArity.Unary>, A, B>
      Kind<F, Optional<B>> traverseOptional(
          final Optional<A> optional,
          final Function<? super A, ? extends Kind<F, ? extends B>> f,
          final Applicative<F> applicative) {

    final Kind<OptionalKind.Witness, A> optionalKind = OptionalKindHelper.OPTIONAL.widen(optional);
    final Kind<F, Kind<OptionalKind.Witness, B>> traversed =
        OptionalTraverse.INSTANCE.traverse(applicative, f, optionalKind);

    return applicative.map(OptionalKindHelper.OPTIONAL::narrow, traversed);
  }

  /**
   * Applies an effectful function to each value in a {@link Map}, preserving the keys and
   * collecting the results in a single effect.
   *
   * <p>This helper traverses all values in the map, applying the effectful function {@code f} to
   * each value while keeping the keys unchanged. The result is a {@code F<Map<K, W>>} where all
   * effects have been sequenced.
   *
   * <p>Each run of the resulting effect builds its own map, an empty one when the map is empty.
   *
   * <p>The rebuilt map is a new map in the source's iteration order, with one entry for each entry
   * of the source, under the source's own key. The map optics here and in {@link
   * IndexedTraversals}, {@code AtInstances}, {@code FocusPaths} and {@code Setter} all build it
   * this way, so a {@code LinkedHashMap} or {@code TreeMap} source comes back in its own order (a
   * {@code TreeMap} does not stay a {@code TreeMap}; collect with {@link
   * #forMapValuesCollecting(Function)} to rebuild the map type).
   *
   * <p>An {@link java.util.IdentityHashMap} comes back an {@code IdentityHashMap}, so keys that are
   * equal but not the same object stay apart; a subclass of one is treated as a plain {@code
   * IdentityHashMap} copied from it, so it is visited, and comes back, in that copy's order. Any
   * other map comes back a {@code LinkedHashMap}, which looks keys up by {@code equals}. A source
   * holding two keys that {@code equals} cannot tell apart, such as a {@code TreeMap} whose
   * comparator is finer than {@code equals}, would lose an entry there, so building the map, once
   * the effects have run, throws an {@link IllegalArgumentException} naming the key, as {@code
   * Map.copyOf} refuses such a map. Reading through the traversal never throws. Traverse an {@code
   * IdentityHashMap} copy of such a map instead, with {@code
   * forMapValuesCollecting(IdentityHashMap::new, rebuild)}, which keeps every entry.
   *
   * @param map The source map to traverse.
   * @param f The effectful function to apply to each value.
   * @param applicative The {@code Applicative} instance for the effect {@code F}.
   * @param <F> The higher-kinded type witness of the applicative effect.
   * @param <K> The type of the map keys.
   * @param <V> The type of the source map values.
   * @param <W> The type of the resulting map values.
   * @return A {@code Kind<F, Map<K, W>>}, representing the transformed map within the applicative
   *     context.
   */
  public static <
          F extends WitnessArity<TypeArity.Unary>,
          K,
          V extends @Nullable Object,
          W extends @Nullable Object>
      Kind<F, Map<K, W>> traverseMapValues(
          final Map<K, V> map,
          final Function<? super V, ? extends Kind<F, ? extends W>> f,
          final Applicative<F> applicative) {

    // The values are traversed as a list and the keys zipped back onto the result, which walks the
    // map once. Accumulating into the effect an entry at a time copies the map being built on every
    // entry, and that is quadratic in the size of the map.
    final MapEntries<K, V> entries = MapEntries.of(map);
    final Kind<F, List<W>> newValues = traverseList(entries.values(), f, applicative);
    return applicative.map(entries::rebuild, newValues);
  }

  /**
   * Traverses a sorted map's values in key order, keeping the source's keys and comparator.
   *
   * <p>The source is read once and left unchanged. Each result is a new {@link TreeMap} built with
   * the source comparator, or in natural order if the comparator is null. The key type is captured
   * at the call, so a caller can pass a map whose key type is a wildcard.
   *
   * @param source the sorted map to traverse
   * @param f the effectful function to apply to each value
   * @param applicative the applicative instance for the effect
   * @param <F> the effect's witness type
   * @param <K> the source and result key type
   * @param <V> the source value type
   * @param <W> the result value type
   * @return the rebuilt sorted map in the applicative effect
   * @since 0.7.0
   */
  public static <
          F extends WitnessArity<TypeArity.Unary>,
          K,
          V extends @Nullable Object,
          W extends @Nullable Object>
      Kind<F, SortedMap<K, W>> traverseSortedMapValues(
          final SortedMap<K, V> source,
          final Function<? super V, ? extends Kind<F, ? extends W>> f,
          final Applicative<F> applicative) {
    final var comparator = source.comparator();
    final MapEntries<K, V> entries = MapEntries.of(source);
    final List<K> keys = entries.keys();
    return applicative.map(
        values -> {
          final SortedMap<K, W> result = new TreeMap<>(comparator);
          for (int i = 0; i < keys.size(); i++) {
            result.put(keys.get(i), values.get(i));
          }
          return result;
        },
        traverseList(entries.values(), f, applicative));
  }

  /**
   * Applies an effectful function to each element of a {@link Set} and collects the results in a
   * single effect.
   *
   * <p>This is a direct application of the {@code traverse} operation for {@code Set}, provided
   * here as a static helper for convenience. It "flips" a {@code Set<A>} and a function {@code A ->
   * F<B>} into a single {@code F<Set<B>>}.
   *
   * <p>The resulting set uses a {@link LinkedHashSet} to preserve iteration order. Note that if the
   * function produces duplicate values, the set will contain only unique elements.
   *
   * @param set The source set to traverse.
   * @param f The effectful function to apply to each element.
   * @param applicative The {@code Applicative} instance for the effect {@code F}.
   * @param <F> The higher-kinded type witness of the applicative effect.
   * @param <A> The element type of the source set.
   * @param <B> The element type of the resulting set.
   * @return A {@code Kind<F, Set<B>>}, representing the collected results within the applicative
   *     context.
   */
  public static <
          F extends WitnessArity<TypeArity.Unary>,
          A extends @Nullable Object,
          B extends @Nullable Object>
      Kind<F, Set<B>> traverseSet(
          final Set<A> set,
          final Function<? super A, ? extends Kind<F, ? extends B>> f,
          final Applicative<F> applicative) {

    if (set.isEmpty()) {
      return applicative.of(Collections.emptySet());
    }

    // Convert to list, traverse efficiently, then convert back to set. The result is unmodifiable,
    // as traverseList's is: an optic modify hands back a new structure, not a mutable view of one.
    final Kind<F, List<B>> listResult = traverseList(new ArrayList<>(set), f, applicative);
    return applicative.map(Traversals::toUnmodifiableSet, listResult);
  }

  /**
   * Applies an effectful function to each element of a {@link Collection} and collects the results
   * in a single effect.
   *
   * <p>This is the {@code traverse} operation behind {@link #forCollection()}, and the one rebuild
   * policy for a {@code Collection}: a {@link Set} source comes back an unmodifiable set in the
   * source's iteration order, built as {@link #traverseSet} builds one, and every other source
   * comes back the unmodifiable list {@link #traverseList} collects into. The limits {@link
   * #forCollection()} describes — a sorted set loses its comparator, a source that is neither list
   * nor set comes back a list — are this method's limits; generated traversals call it so that a
   * {@code Collection} component rebuilds the same way whichever annotation reads it.
   *
   * @param collection The source collection to traverse.
   * @param f The effectful function to apply to each element.
   * @param applicative The {@code Applicative} instance for the effect {@code F}.
   * @param <F> The higher-kinded type witness of the applicative effect.
   * @param <A> The element type of the source collection.
   * @param <B> The element type of the resulting collection.
   * @return A {@code Kind<F, Collection<B>>}, representing the collected results within the
   *     applicative context.
   * @since 0.4.10
   */
  public static <
          F extends WitnessArity<TypeArity.Unary>,
          A extends @Nullable Object,
          B extends @Nullable Object>
      Kind<F, Collection<B>> traverseCollection(
          final Collection<A> collection,
          final Function<? super A, ? extends Kind<F, ? extends B>> f,
          final Applicative<F> applicative) {

    final boolean fromASet = collection instanceof Set<?>;
    if (collection.isEmpty()) {
      return applicative.of(fromASet ? Set.of() : List.of());
    }

    final Kind<F, List<B>> listResult = traverseList(new ArrayList<>(collection), f, applicative);
    return applicative.map(
        modified -> fromASet ? toUnmodifiableSet(modified) : modified, listResult);
  }

  /**
   * Applies an effectful function to each element of an array and collects the results in a single
   * effect.
   *
   * <p>This is a direct application of the {@code traverse} operation for arrays, provided here as
   * a static helper for convenience. It "flips" an {@code A[]} and a function {@code A -> F<B>}
   * into a single {@code F<List<B>>}.
   *
   * <p>The resulting list has the same length as the source array, with each element transformed by
   * the function. It is unmodifiable, as the list {@link #traverseList} collects is.
   *
   * @param array The source array to traverse.
   * @param f The effectful function to apply to each element.
   * @param applicative The {@code Applicative} instance for the effect {@code F}.
   * @param <F> The higher-kinded type witness of the applicative effect.
   * @param <A> The element type of the source array.
   * @param <B> The element type of the resulting list.
   * @return A {@code Kind<F, List<B>>}, representing the collected results within the applicative
   *     context. Note: Returns a List because creating generic arrays at runtime is not type-safe
   *     in Java.
   */
  public static <
          F extends WitnessArity<TypeArity.Unary>,
          A extends @Nullable Object,
          B extends @Nullable Object>
      Kind<F, List<B>> traverseArray(
          final A[] array,
          final Function<? super A, ? extends Kind<F, ? extends B>> f,
          final Applicative<F> applicative) {

    return traverseList(Arrays.asList(array), f, applicative);
  }

  /**
   * Applies an effectful function to both elements of a {@link Tuple2} where both elements are of
   * the same type, collecting the results in a single effect.
   *
   * <p>This helper traverses both positions in the tuple, applying the effectful function {@code f}
   * to each element. The result is {@code F<Tuple2<B, B>>} where both effects have been sequenced.
   *
   * <p>{@code f} runs on the first element, then on the second. Under an applicative whose {@link
   * Applicative#map2Lazy} stops at a failure, such as {@code Either}'s, it does not run on the
   * second when the first fails.
   *
   * @param tuple The source tuple to traverse.
   * @param f The effectful function to apply to each element.
   * @param applicative The {@code Applicative} instance for the effect {@code F}.
   * @param <F> The higher-kinded type witness of the applicative effect.
   * @param <A> The element type of the source tuple.
   * @param <B> The element type of the resulting tuple.
   * @return A {@code Kind<F, Tuple2<B, B>>}, representing the transformed tuple within the
   *     applicative context.
   */
  public static <F extends WitnessArity<TypeArity.Unary>, A, B>
      Kind<F, Tuple2<B, B>> traverseTuple2Both(
          final Tuple2<A, A> tuple,
          final Function<? super A, ? extends Kind<F, ? extends B>> f,
          final Applicative<F> applicative) {

    @SuppressWarnings("unchecked")
    final Kind<F, B> first = (Kind<F, B>) f.apply(tuple._1());

    return applicative.map2Lazy(first, () -> f.apply(tuple._2()), Tuple2::new);
  }

  /**
   * Traverse a list with speculative execution for each element. Both functions are applied to each
   * element {@link #traverseList} reaches, and {@code ifS} then keeps the effect the predicate
   * picked. Where only the chosen function should run, choose inside the function given to {@link
   * #traverseList}, as {@link Traversal#branch} does for a traversal.
   *
   * <p>Example:
   *
   * <pre>{@code
   * // Cache and API are both called for every id; the predicate picks which result is kept
   * List<UserId> ids = List.of(id1, id2, id3);
   * Kind<F, List<User>> users = Traversals.speculativeTraverseList(
   *   ids,
   *   id -> cacheHas(id),           // Predicate
   *   id -> fetchFromCache(id),     // Fast path
   *   id -> fetchFromAPI(id),       // Slow path
   *   selective
   * );
   * }</pre>
   *
   * @param list The list to traverse
   * @param predicate Determines which branch to take for each element
   * @param thenBranch Function whose result is kept when the predicate is true
   * @param elseBranch Function whose result is kept when the predicate is false
   * @param selective The Selective instance
   * @param <F> The effect type
   * @param <A> The element type of the input list
   * @param <B> The element type of the output list
   * @return The transformed list wrapped in the effect
   */
  public static <
          F extends WitnessArity<TypeArity.Unary>,
          A extends @Nullable Object,
          B extends @Nullable Object>
      Kind<F, List<B>> speculativeTraverseList(
          final List<A> list,
          final Predicate<? super A> predicate,
          final Function<? super A, ? extends Kind<F, B>> thenBranch,
          final Function<? super A, ? extends Kind<F, B>> elseBranch,
          final Selective<F> selective) {
    // Wrap each element in a selective conditional
    final Function<A, Kind<F, B>> selectiveF =
        a ->
            selective.ifS(
                selective.of(predicate.test(a)), thenBranch.apply(a), elseBranch.apply(a));

    // Use the standard traverse implementation
    return traverseList(list, selectiveF, selective);
  }

  /**
   * Traverse a list, applying a function only to elements that match a predicate. Elements that
   * don't match are left unchanged.
   *
   * <p>Example:
   *
   * <pre>{@code
   * // Only validate emails that look valid
   * List<String> emails = List.of("valid@example.com", "invalid", "another@example.com");
   * Kind<F, List<String>> result = Traversals.traverseListIf(
   *   emails,
   *   email -> email.contains("@"),
   *   email -> validateEmailInDatabase(email),
   *   selective
   * );
   * }</pre>
   *
   * @param list The list to traverse
   * @param predicate Determines which elements to process
   * @param f Function to apply to matching elements
   * @param selective The Selective instance
   * @param <F> The effect type
   * @param <A> The element type
   * @return The transformed list wrapped in the effect
   */
  public static <F extends WitnessArity<TypeArity.Unary>, A extends @Nullable Object>
      Kind<F, List<A>> traverseListIf(
          final List<A> list,
          final Predicate<? super A> predicate,
          final Function<? super A, ? extends Kind<F, A>> f,
          final Selective<F> selective) {
    final Function<A, Kind<F, A>> conditionalF =
        a -> {
          if (predicate.test(a)) {
            return f.apply(a);
          } else {
            return selective.of(a);
          }
        };

    return traverseList(list, conditionalF, selective);
  }

  /**
   * Traverse a list, stopping when a predicate is met. Elements after the stopping point are left
   * unchanged.
   *
   * <p>This implementation uses the State monad to track whether we've stopped, making it purely
   * functional, referentially transparent, and thread-safe.
   *
   * <p>Example:
   *
   * <pre>{@code
   * // Process items until we hit an error
   * List<Task> tasks = List.of(task1, task2, task3);
   * Kind<F, List<Task>> result = Traversals.traverseListUntil(
   *   tasks,
   *   task -> task.hasError(),
   *   task -> processTask(task),
   *   selective
   * );
   * }</pre>
   *
   * @param list The list to traverse
   * @param stopCondition Predicate that triggers stopping
   * @param f Function to apply to elements before stopping
   * @param selective The Selective instance
   * @param <F> The effect type
   * @param <A> The element type
   * @return The transformed list wrapped in the effect
   */
  public static <F extends WitnessArity<TypeArity.Unary>, A extends @Nullable Object>
      Kind<F, List<A>> traverseListUntil(
          final List<A> list,
          final Predicate<? super A> stopCondition,
          final Function<? super A, ? extends Kind<F, A>> f,
          final Selective<F> selective) {

    // Create a stateful function that tracks whether we've stopped
    final Function<A, State<Boolean, Kind<F, A>>> statefulF =
        a ->
            State.<Boolean, Boolean>inspect(stopped -> stopped || stopCondition.test(a))
                .flatMap(
                    shouldStop -> {
                      if (shouldStop) {
                        return State.set(true).map(_ -> selective.of(a));
                      } else {
                        return State.pure(f.apply(a));
                      }
                    });

    // Map each element through the stateful function
    final List<State<Boolean, Kind<F, A>>> statefulComputations =
        list.stream().map(statefulF).collect(Collectors.toList());

    // Sequence the stateful computations
    final State<Boolean, List<Kind<F, A>>> sequencedState = sequenceStateList(statefulComputations);

    // Run the state computation (initial state: false = not stopped)
    final StateTuple<Boolean, List<Kind<F, A>>> result = sequencedState.run(false);

    // Now sequence the effects within F
    final List<Kind<F, A>> effectsList = result.value();
    return traverseList(effectsList, Function.identity(), selective);
  }

  /**
   * Sequences a list of State computations into a State of a list.
   *
   * <p>This implementation uses {@link Trampoline} for stack safety whilst maintaining functional
   * purity. The previous imperative loop implementation has been replaced with a tail-recursive
   * algorithm executed via Trampoline, preventing {@code StackOverflowError} with arbitrarily large
   * lists whilst preserving referential transparency.
   *
   * <p>The naive functional approach using {@code Stream.reduce} with {@code flatMap} creates
   * deeply nested closures that cause {@code StackOverflowError} with large lists (>1000 elements).
   * Trampoline eliminates this issue by converting recursion into iteration.
   *
   * @param states List of State computations to sequence
   * @param <S> The state type
   * @param <A> The value type
   * @return A State computation that produces a list of all values
   */
  static <S, A> State<S, List<A>> sequenceStateList(final List<State<S, A>> states) {
    return State.of(
        initialState -> {
          final List<A> resultList = new ArrayList<>(states.size());
          final Trampoline<StateTuple<S, List<A>>> trampoline =
              sequenceStateListTrampoline(states, 0, initialState, resultList);
          return trampoline.run();
        });
  }

  /**
   * Tail-recursive helper for sequencing State computations using Trampoline.
   *
   * <p>This method processes the list of State computations recursively, building up the result
   * list and threading state through. Each recursive call is wrapped in {@link Trampoline#defer} to
   * ensure stack safety.
   *
   * @param states The list of State computations to sequence
   * @param index The current index in the list
   * @param currentState The current state value
   * @param resultList The accumulated list of results (mutated for efficiency)
   * @param <S> The state type
   * @param <A> The value type
   * @return A Trampoline that will produce the final StateTuple when run
   */
  private static <S, A> Trampoline<StateTuple<S, List<A>>> sequenceStateListTrampoline(
      final List<State<S, A>> states,
      final int index,
      final S currentState,
      final List<A> resultList) {
    // Base case: processed all states
    if (index >= states.size()) {
      return Trampoline.done(new StateTuple<>(resultList, currentState));
    }

    // Recursive case: process next state
    final StateTuple<S, A> result = states.get(index).run(currentState);
    resultList.add(result.value());

    return Trampoline.defer(
        () -> sequenceStateListTrampoline(states, index + 1, result.state(), resultList));
  }

  /**
   * Converts a {@link Traversal} into a {@link Lens} focusing on a list of all traversed elements.
   *
   * <p>This powerful combinator allows you to extract all focused elements as a list, manipulate
   * that list using standard list operations (sorting, reversing, filtering, etc.), and write the
   * results back to the structure.
   *
   * <p>The getter extracts all focused elements into a mutable {@link List}. The setter distributes
   * the list elements back to the original positions. If the new list has fewer elements than the
   * original, the remaining positions retain their original values. If the new list has more
   * elements, the extra elements are ignored.
   *
   * <p>Example use cases:
   *
   * <ul>
   *   <li>Sorting focused elements
   *   <li>Reversing focused elements
   *   <li>Removing duplicates
   *   <li>Applying list algorithms to traversal focuses
   * </ul>
   *
   * <p>Example:
   *
   * <pre>{@code
   * // Sort all names in a list of users
   * Traversal<List<User>, String> userNames = Traversals.<User>forList()
   *     .andThen(userNameLens.asTraversal());
   * Lens<List<User>, List<String>> namesLens = Traversals.partsOf(userNames);
   *
   * List<User> users = List.of(
   *     new User("Charlie", 30),
   *     new User("Alice", 25),
   *     new User("Bob", 35)
   * );
   *
   * // Get all names as a list
   * List<String> names = namesLens.get(users);  // ["Charlie", "Alice", "Bob"]
   *
   * // Sort the names
   * List<String> sorted = new ArrayList<>(names);
   * Collections.sort(sorted);
   *
   * // Set them back
   * List<User> result = namesLens.set(sorted, users);
   * // Result: [User("Alice", 30), User("Bob", 25), User("Charlie", 35)]
   * }</pre>
   *
   * @param traversal The traversal to convert into a lens
   * @param <S> The type of the source structure
   * @param <A> The type of the focused elements
   * @return A lens focusing on a list of all traversed elements
   */
  public static <S extends @Nullable Object, A extends @Nullable Object> Lens<S, List<A>> partsOf(
      final Traversal<S, A> traversal) {
    return Lens.of(
        // Getter: collect all elements into a mutable list
        source -> getAll(traversal, source),
        // Setter: distribute list elements back to original positions
        (source, newList) -> {
          final AtomicInteger index = new AtomicInteger(0);
          return modify(
              traversal,
              oldValue -> {
                int i = index.getAndIncrement();
                return i < newList.size() ? newList.get(i) : oldValue;
              },
              source);
        });
  }

  /**
   * Sorts the elements focused by a traversal using their natural ordering.
   *
   * <p>This is a convenience method that uses {@link #partsOf} to extract all focused elements,
   * sort them, and write them back.
   *
   * <p>Example:
   *
   * <pre>{@code
   * Traversal<List<User>, Integer> userAges = Traversals.<User>forList()
   *     .andThen(userAgeLens.asTraversal());
   *
   * List<User> users = List.of(
   *     new User("Alice", 30),
   *     new User("Bob", 25),
   *     new User("Charlie", 35)
   * );
   *
   * List<User> sorted = Traversals.sorted(userAges, users);
   * // Result: [User("Alice", 25), User("Bob", 30), User("Charlie", 35)]
   * // Note: ages are sorted, not users themselves
   * }</pre>
   *
   * @param traversal The traversal focusing on elements to sort
   * @param source The source structure
   * @param <S> The type of the source structure
   * @param <A> The type of the focused elements (must be Comparable)
   * @return A new structure with focused elements sorted
   */
  public static <S extends @Nullable Object, A extends Comparable<? super A>> S sorted(
      final Traversal<S, A> traversal, final S source) {
    final Lens<S, List<A>> partsLens = partsOf(traversal);
    final List<A> parts = new ArrayList<>(partsLens.get(source));
    Collections.sort(parts);
    return partsLens.set(parts, source);
  }

  /**
   * Sorts the elements focused by a traversal using a custom comparator.
   *
   * <p>This is a convenience method that uses {@link #partsOf} to extract all focused elements,
   * sort them with the provided comparator, and write them back.
   *
   * <p>Example:
   *
   * <pre>{@code
   * Traversal<List<User>, String> userNames = Traversals.<User>forList()
   *     .andThen(userNameLens.asTraversal());
   *
   * List<User> users = List.of(
   *     new User("charlie", 30),
   *     new User("Alice", 25),
   *     new User("bob", 35)
   * );
   *
   * // Sort names case-insensitively
   * List<User> sorted = Traversals.sorted(userNames, String.CASE_INSENSITIVE_ORDER, users);
   * // Result: [User("Alice", 30), User("bob", 25), User("charlie", 35)]
   * }</pre>
   *
   * @param traversal The traversal focusing on elements to sort
   * @param comparator The comparator to use for sorting
   * @param source The source structure
   * @param <S> The type of the source structure
   * @param <A> The type of the focused elements
   * @return A new structure with focused elements sorted
   */
  public static <S extends @Nullable Object, A extends @Nullable Object> S sorted(
      final Traversal<S, A> traversal, final Comparator<? super A> comparator, final S source) {
    final Lens<S, List<A>> partsLens = partsOf(traversal);
    final List<A> parts = new ArrayList<>(partsLens.get(source));
    parts.sort(comparator);
    return partsLens.set(parts, source);
  }

  /**
   * Reverses the order of elements focused by a traversal.
   *
   * <p>This is a convenience method that uses {@link #partsOf} to extract all focused elements,
   * reverse them, and write them back.
   *
   * <p>Example:
   *
   * <pre>{@code
   * Traversal<List<User>, String> userNames = Traversals.<User>forList()
   *     .andThen(userNameLens.asTraversal());
   *
   * List<User> users = List.of(
   *     new User("Alice", 25),
   *     new User("Bob", 30),
   *     new User("Charlie", 35)
   * );
   *
   * List<User> reversed = Traversals.reversed(userNames, users);
   * // Result: [User("Charlie", 25), User("Bob", 30), User("Alice", 35)]
   * // Note: names are reversed, not users themselves
   * }</pre>
   *
   * @param traversal The traversal focusing on elements to reverse
   * @param source The source structure
   * @param <S> The type of the source structure
   * @param <A> The type of the focused elements
   * @return A new structure with focused elements reversed
   */
  public static <S extends @Nullable Object, A extends @Nullable Object> S reversed(
      final Traversal<S, A> traversal, final S source) {
    final Lens<S, List<A>> partsLens = partsOf(traversal);
    final List<A> parts = new ArrayList<>(partsLens.get(source));
    Collections.reverse(parts);
    return partsLens.set(parts, source);
  }

  /**
   * Removes duplicate elements from the focus of a traversal, preserving first occurrences.
   *
   * <p>This is a convenience method that uses {@link #partsOf} to extract all focused elements,
   * remove duplicates while preserving order, and write them back. Since the resulting list may
   * have fewer elements than the original, any positions beyond the deduplicated list retain their
   * original values.
   *
   * <p>Example:
   *
   * <pre>{@code
   * Traversal<List<User>, String> userNames = Traversals.<User>forList()
   *     .andThen(userNameLens.asTraversal());
   *
   * List<User> users = List.of(
   *     new User("Alice", 25),
   *     new User("Bob", 30),
   *     new User("Alice", 35),
   *     new User("Charlie", 40)
   * );
   *
   * List<User> distinct = Traversals.distinct(userNames, users);
   * // Result: [User("Alice", 25), User("Bob", 30), User("Charlie", 35), User("Charlie", 40)]
   * // "Alice" appears only once, "Charlie" fills third position, fourth keeps original
   * }</pre>
   *
   * @param traversal The traversal focusing on elements to deduplicate
   * @param source The source structure
   * @param <S> The type of the source structure
   * @param <A> The type of the focused elements
   * @return A new structure with duplicate focused elements removed
   */
  public static <S extends @Nullable Object, A extends @Nullable Object> S distinct(
      final Traversal<S, A> traversal, final S source) {
    final Lens<S, List<A>> partsLens = partsOf(traversal);
    final List<A> parts = partsLens.get(source);
    // Use LinkedHashSet to preserve order while removing duplicates
    final List<A> distinctParts = new ArrayList<>(new LinkedHashSet<>(parts));
    return partsLens.set(distinctParts, source);
  }
}
