// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.optics;

import java.util.*;
import java.util.function.BiFunction;
import java.util.function.Function;
import org.higherkindedj.hkt.Applicative;
import org.higherkindedj.hkt.Kind;
import org.higherkindedj.hkt.TypeArity;
import org.higherkindedj.hkt.WitnessArity;
import org.higherkindedj.hkt.internal.BalancedTraverse;
import org.higherkindedj.optics.internal.MapEntries;
import org.jspecify.annotations.Nullable;

/**
 * A **Setter** is a write-only optic that can modify focused elements without necessarily reading
 * them. Think of it as a functional "modifier" that provides a composable way to update values
 * within structures.
 *
 * <p>A Setter is the right tool for:
 *
 * <ul>
 *   <li>Modifying elements when you only need to transform them, not read them
 *   <li>Updating potentially multiple elements in a structure (like a {@link Traversal})
 *   <li>Creating write-only access to parts of a data structure
 * </ul>
 *
 * <p>A Setter is more general than a {@link Lens} in the sense that it can modify multiple elements
 * (like a Traversal) but doesn't need to provide read access. However, it's also more restricted
 * because it can't extract values.
 *
 * <p>Every {@link Lens} and {@link Traversal} can be viewed as a Setter, but not every Setter can
 * be a Lens or Traversal.
 *
 * <p><b>Example usage:</b>
 *
 * <pre>{@code
 * record Person(String name, int age) {}
 *
 * // Create a setter for the name field
 * Setter<Person, String> nameSetter = Setter.of(
 *   f -> person -> new Person(f.apply(person.name()), person.age())
 * );
 *
 * Person person = new Person("John", 30);
 * Person updated = nameSetter.modify(String::toUpperCase, person);
 * // updated = Person("JOHN", 30)
 *
 * Person set = nameSetter.set("Jane", person);
 * // set = Person("Jane", 30)
 * }</pre>
 *
 * @param <S> The source type (the structure being modified).
 * @param <A> The focus type (the values being modified).
 */
public interface Setter<S extends @Nullable Object, A extends @Nullable Object>
    extends Optic<S, S, A, A> {

  /**
   * Modifies the focused elements using a pure function.
   *
   * <p>This is the core operation of a Setter. It applies the modifier function to all focused
   * elements and returns the updated structure.
   *
   * @param f The function to apply to each focused element.
   * @param source The source structure.
   * @return The modified structure.
   */
  S modify(Function<A, A> f, S source);

  /**
   * Sets all focused elements to a specific value.
   *
   * <p>This is equivalent to {@code modify(a -> value, source)}.
   *
   * @param value The value to set.
   * @param source The source structure.
   * @return The modified structure with all focused elements set to the given value.
   */
  default S set(A value, S source) {
    return modify(a -> value, source);
  }

  /**
   * Composes this {@code Setter<S, A>} with another {@code Setter<A, B>} to create a new {@code
   * Setter<S, B>}.
   *
   * <p>Example:
   *
   * <pre>{@code
   * Setter<Person, Address> addressSetter = ...;
   * Setter<Address, String> citySetter = ...;
   * Setter<Person, String> personCitySetter = addressSetter.andThen(citySetter);
   * }</pre>
   *
   * @param other The Setter to compose with.
   * @param <B> The type of the final focused values.
   * @return A new composed Setter.
   */
  default <B extends @Nullable Object> Setter<S, B> andThen(Setter<A, B> other) {
    Setter<S, A> self = this;
    return new Setter<>() {
      @Override
      public S modify(Function<B, B> f, S source) {
        return self.modify(a -> other.modify(f, a), source);
      }

      @Override
      public <F extends WitnessArity<TypeArity.Unary>> Kind<F, S> modifyF(
          Function<B, Kind<F, B>> f, S s, Applicative<F> app) {
        return self.modifyF(a -> other.modifyF(f, a, app), s, app);
      }
    };
  }

  /**
   * Converts this Setter to a {@link Traversal}.
   *
   * <p>This is always valid since a Setter satisfies the requirements of a Traversal (it can
   * traverse and modify elements with effects).
   *
   * @return A Traversal view of this Setter.
   */
  default Traversal<S, A> asTraversal() {
    Setter<S, A> self = this;
    return new Traversal<>() {
      @Override
      public <F extends WitnessArity<TypeArity.Unary>> Kind<F, S> modifyF(
          Function<A, Kind<F, A>> f, S s, Applicative<F> app) {
        return self.modifyF(f, s, app);
      }
    };
  }

  /**
   * Creates a Setter from a modification function.
   *
   * <p>The modification function takes a pure transformation {@code A -> A} and returns a structure
   * transformation {@code S -> S}. This is the canonical way to define a Setter.
   *
   * <p>Example:
   *
   * <pre>{@code
   * // Setter for all elements in a list
   * Setter<List<String>, String> listSetter = Setter.of(
   *   f -> list -> list.stream().map(f).toList()
   * );
   *
   * // Setter for a record field
   * Setter<Person, String> nameSetter = Setter.of(
   *   f -> person -> new Person(f.apply(person.name()), person.age())
   * );
   * }</pre>
   *
   * @param over The function that lifts element transformations to structure transformations.
   * @param <S> The source type.
   * @param <A> The focus type.
   * @return A new Setter.
   */
  static <S extends @Nullable Object, A extends @Nullable Object> Setter<S, A> of(
      Function<Function<A, A>, Function<S, S>> over) {
    return new Setter<>() {
      @Override
      public S modify(Function<A, A> f, S source) {
        return over.apply(f).apply(source);
      }

      @Override
      public <F extends WitnessArity<TypeArity.Unary>> Kind<F, S> modifyF(
          Function<A, Kind<F, A>> f, S s, Applicative<F> app) {
        // Cannot implement modifyF without access to the focused element.
        // Use Setter.fromGetSet() for effectful modifications.
        throw new UnsupportedOperationException(
            "modifyF is not supported for Setters created via of(). Use Setter.fromGetSet() to"
                + " create a Setter that supports effectful modifications.");
      }
    };
  }

  /**
   * Creates a Setter from a getter and setter pair.
   *
   * <p>This is useful when you have both get and set operations but want to create a write-only
   * view. The resulting Setter will focus on exactly one element.
   *
   * <p>Example:
   *
   * <pre>{@code
   * Setter<Person, String> nameSetter = Setter.fromGetSet(
   *   Person::name,
   *   (person, name) -> new Person(name, person.age())
   * );
   * }</pre>
   *
   * @param getter The function to extract the current value.
   * @param setter The function to create an updated structure.
   * @param <S> The source type.
   * @param <A> The focus type.
   * @return A new Setter.
   */
  static <S extends @Nullable Object, A extends @Nullable Object> Setter<S, A> fromGetSet(
      Function<S, A> getter, BiFunction<S, A, S> setter) {
    return new Setter<>() {
      @Override
      public S modify(Function<A, A> f, S source) {
        return setter.apply(source, f.apply(getter.apply(source)));
      }

      @Override
      public <F extends WitnessArity<TypeArity.Unary>> Kind<F, S> modifyF(
          Function<A, Kind<F, A>> f, S s, Applicative<F> app) {
        Kind<F, A> fa = f.apply(getter.apply(s));
        return app.map(a -> setter.apply(s, a), fa);
      }
    };
  }

  /**
   * Creates a Setter that modifies all elements in a list.
   *
   * <p>Example:
   *
   * <pre>{@code
   * Setter<List<Integer>, Integer> listElements = Setter.forList();
   * List<Integer> doubled = listElements.modify(x -> x * 2, List.of(1, 2, 3));
   * // doubled = [2, 4, 6]
   * }</pre>
   *
   * <p>{@code modifyF} applies {@code f} to the elements in order and joins the effects as {@code
   * ListTraverse.traverse} does: runs of 32 left to right, and the runs as a balanced tree. Under
   * an applicative whose {@link Applicative#map2Lazy} stops at a failure, such as {@code Either}'s,
   * it does not apply {@code f} after the first one that fails.
   *
   * @param <A> The element type.
   * @return A Setter for list elements.
   */
  static <A extends @Nullable Object> Setter<List<A>, A> forList() {
    return new Setter<>() {
      @Override
      public List<A> modify(Function<A, A> f, List<A> source) {
        return source.stream().map(f).toList();
      }

      @Override
      public <F extends WitnessArity<TypeArity.Unary>> Kind<F, List<A>> modifyF(
          Function<A, Kind<F, A>> f, List<A> s, Applicative<F> app) {
        return BalancedTraverse.traverse(s, f, app);
      }
    };
  }

  /**
   * Creates a Setter that modifies all values in a map.
   *
   * <p>Example:
   *
   * <pre>{@code
   * Setter<Map<String, Integer>, Integer> mapValues = Setter.forMapValues();
   * Map<String, Integer> doubled = mapValues.modify(x -> x * 2,
   *   Map.of("a", 1, "b", 2));
   * // doubled = {a=2, b=4}
   * }</pre>
   *
   * <p>The modified map is a new map in the source's iteration order, with one entry for each entry
   * of the source, under the source's own key. An {@link IdentityHashMap} comes back an {@code
   * IdentityHashMap}, so keys that are equal but not the same object stay apart, and a subclass of
   * one comes back a plain one in that map's own order. Any other map comes back a {@link
   * LinkedHashMap}, which looks keys up by {@code equals}. A source holding two keys that {@code
   * equals} cannot tell apart would lose an entry there, so it is refused with an {@link
   * IllegalArgumentException} naming the key, as {@code Map.copyOf} refuses it.
   *
   * <p>{@code modifyF} applies {@code f} to the values in order and joins the effects as {@code
   * ListTraverse.traverse} does: runs of 32 left to right, and the runs as a balanced tree. Under
   * an applicative whose {@link Applicative#map2Lazy} stops at a failure, such as {@code Either}'s,
   * it does not apply {@code f} after the first one that fails.
   *
   * @param <K> The key type.
   * @param <V> The value type.
   * @return A Setter for map values.
   */
  static <K, V extends @Nullable Object> Setter<Map<K, V>, V> forMapValues() {
    return new Setter<>() {
      @Override
      public Map<K, V> modify(Function<V, V> f, Map<K, V> source) {
        // The copy has the source's keys, so replacing its values never moves an entry.
        Map<K, V> result = MapEntries.mutableCopy(source);
        result.replaceAll((key, value) -> f.apply(value));
        return result;
      }

      @Override
      public <F extends WitnessArity<TypeArity.Unary>> Kind<F, Map<K, V>> modifyF(
          Function<V, Kind<F, V>> f, Map<K, V> s, Applicative<F> app) {
        // Read the entries once, apply f to each value in that order, and build the map at the end
        MapEntries<K, V> entries = MapEntries.of(s);
        return app.map(entries::rebuild, BalancedTraverse.traverse(entries.values(), f, app));
      }
    };
  }

  /**
   * Creates a Setter that does nothing (identity setter).
   *
   * <p>This setter passes through modifications without applying them. Useful as a base case for
   * composition.
   *
   * @param <S> The source type.
   * @return An identity Setter.
   */
  static <S extends @Nullable Object> Setter<S, S> identity() {
    return new Setter<>() {
      @Override
      public S modify(Function<S, S> f, S source) {
        return f.apply(source);
      }

      @Override
      public <F extends WitnessArity<TypeArity.Unary>> Kind<F, S> modifyF(
          Function<S, Kind<F, S>> f, S s, Applicative<F> app) {
        return f.apply(s);
      }
    };
  }
}
