// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.optics;

import java.util.Optional;
import java.util.function.Function;
import java.util.function.Predicate;
import org.higherkindedj.hkt.Applicative;
import org.higherkindedj.hkt.Kind;
import org.higherkindedj.hkt.Monoid;
import org.higherkindedj.hkt.Selective;
import org.higherkindedj.hkt.TypeArity;
import org.higherkindedj.hkt.WitnessArity;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/**
 * A **Traversal** is a versatile optic that can focus on zero or more parts 'A' within a larger
 * structure 'S'. Think of it as a functional "search-and-replace" or a bulk update tool 🗺️.
 *
 * <p>A Traversal is the right tool for "has-many" relationships, such as operating on every element
 * in a {@code List} or {@code Set}. It is the most general of the core optics, capable of modifying
 * all focused parts simultaneously within an {@link Applicative} context.
 *
 * <p>Both {@link Lens} and {@link Prism} can be viewed as specialised {@code Traversal}s:
 *
 * <ul>
 *   <li>A {@code Lens} is a {@code Traversal} that focuses on exactly one item.
 *   <li>A {@code Prism} is a {@code Traversal} that focuses on zero or one item.
 * </ul>
 *
 * <p>It extends the generic {@link Optic}, specialising it for {@code S = T} and {@code A = B}.
 *
 * @param <S> The type of the whole structure (e.g., a {@code List<User>}).
 * @param <A> The type of the focused parts (e.g., the {@code User} elements).
 */
public interface Traversal<S extends @Nullable Object, A extends @Nullable Object>
    extends Optic<S, S, A, A> {

  /**
   * {@inheritDoc}
   *
   * <p>This is the core operation of a {@code Traversal}. It modifies all focused parts {@code A}
   * within a structure {@code S} by applying a function that returns a value in an {@link
   * Applicative} context {@code F}.
   *
   * <p>The {@link Applicative} instance is crucial as it defines how to combine the results of
   * modifying multiple parts (e.g., fail-fast for {@code Optional}, accumulate for {@code
   * Validated}, or run in parallel for a concurrent data type).
   *
   * @param <F> The witness type for the {@link Applicative} context.
   * @param f The effectful function to apply to each focused part.
   * @param source The whole structure to operate on.
   * @param applicative The {@link Applicative} instance for the context {@code F}.
   * @return The updated structure {@code S}, itself wrapped in the context {@code F}.
   */
  @Override
  <F extends WitnessArity<TypeArity.Unary>> Kind<F, S> modifyF(
      Function<A, Kind<F, A>> f, S source, Applicative<F> applicative);

  /**
   * Modifies all focused parts {@code A} within a structure {@code S} using a pure, non-effectful
   * function.
   *
   * <p>The default implementation runs {@link #modifyF(Function, Object, Applicative)} through a
   * package-private identity applicative, so traversals that implement only {@code modifyF} work
   * automatically. Leaf traversals and composites override this method to apply {@code f} directly
   * without applicative wrapping.
   *
   * @param f The pure function to apply to each focused part.
   * @param source The whole structure to operate on.
   * @return The updated structure {@code S}.
   */
  default S modify(Function<A, A> f, S source) {
    Kind<IdForTraversal.Witness, S> result =
        modifyF(a -> new IdForTraversal<>(f.apply(a)), source, IdForTraversal.APPLICATIVE);
    return IdForTraversal.narrow(result).value();
  }

  /**
   * Converts this {@code Traversal} to a read-only {@link Fold}.
   *
   * <p>This is always possible because a {@code Traversal} can be viewed as a read-only query that
   * focuses on zero or more elements. The resulting {@code Fold} discards the modification
   * capability and retains only the ability to extract and aggregate focused parts.
   *
   * <p>The fold runs {@link #modifyF} in a constant applicative, so it combines through {@link
   * Monoid#combine} rather than {@link Monoid#combineAll}, preserving the applicative join order
   * and stopping early on queries such as {@link Fold#exists}. For a copying monoid that needs
   * linear {@code combineAll} — or a custom traversal that combines one focus at a time — fold
   * {@code asFold().getAll(source)} with {@link Monoid#combineMapped} instead.
   *
   * <p>Example:
   *
   * <pre>{@code
   * Traversal<Order, Product> itemsTraversal = OrderTraversals.items();
   * Fold<Order, Product> itemsFold = itemsTraversal.asFold();
   *
   * // Now use Fold operations like getAll, foldMap, exists, etc.
   * List<Product> products = itemsFold.getAll(order);
   * boolean hasExpensive = itemsFold.exists(p -> p.price() > 100, order);
   * }</pre>
   *
   * @return A {@link Fold} that represents this {@code Traversal} as a read-only optic.
   */
  default Fold<S, A> asFold() {
    Traversal<S, A> self = this;
    return new Fold<>() {
      @Override
      public <M> M foldMap(Monoid<M> monoid, Function<? super A, ? extends M> f, S source) {
        // Use the Const applicative to accumulate monoidal values through modifyF.
        // Each focused element A is mapped to M via f, and the Const applicative
        // combines them using the monoid, discarding any structural modifications.
        Applicative<ConstForFold.Witness<M>> constApp = ConstForFold.applicative(monoid);
        Kind<ConstForFold.Witness<M>, S> result =
            self.modifyF(a -> new ConstForFold<>(f.apply(a)), source, constApp);
        return ConstForFold.narrow(result).value();
      }
    };
  }

  /**
   * Composes this {@code Traversal<S, A>} with another {@code Traversal<A, B>} to create a new
   * {@code Traversal<S, B>}.
   *
   * <p>This specialised overload is kept for convenience to ensure the result is correctly and
   * conveniently typed as a {@code Traversal}. For example, composing a traversal for a {@code
   * List<Team>} with one for a {@code List<Player>} results in a traversal for every {@code Player}
   * in the nested structure.
   *
   * @param other The {@link Traversal} to compose with.
   * @param <B> The type of the final focused parts.
   * @return A new, composed {@link Traversal}.
   */
  default <B extends @Nullable Object> Traversal<S, B> andThen(final Traversal<A, B> other) {
    Traversal<S, A> self = this;
    // Use the generic 'andThen' from the parent Optic interface
    // and wrap the result back into the Traversal interface.
    final Optic<S, S, B, B> composedOptic = Optic.super.andThen(other);
    return new Traversal<>() {
      @Override
      public <F extends WitnessArity<TypeArity.Unary>> Kind<F, S> modifyF(
          Function<B, Kind<F, B>> f, S s, Applicative<F> app) {
        // The actual composition logic is handled by the parent.
        return composedOptic.modifyF(f, s, app);
      }

      @Override
      public S modify(Function<B, B> f, S source) {
        return self.modify(a -> other.modify(f, a), source);
      }
    };
  }

  /**
   * Composes this {@code Traversal<S, A>} with a {@code Lens<A, B>} to create a new {@code
   * Traversal<S, B>}.
   *
   * <p>This allows you to focus through multiple elements (via the Traversal) and then zoom into a
   * specific field of each element (via the Lens).
   *
   * <p>Example: If you have a traversal for all users in a list and a lens for the "email" field,
   * composing them gives you a traversal for all email addresses.
   *
   * @param lens The {@link Lens} to compose with.
   * @param <B> The type of the final focused parts.
   * @return A new, composed {@link Traversal}.
   */
  default <B extends @Nullable Object> Traversal<S, B> andThen(final Lens<A, B> lens) {
    Traversal<S, A> self = this;
    return new Traversal<>() {
      @Override
      public <F extends WitnessArity<TypeArity.Unary>> Kind<F, S> modifyF(
          Function<B, Kind<F, B>> f, S source, Applicative<F> app) {
        // For each A in the traversal, use the lens to modify B
        return self.modifyF(
            a -> {
              B b = lens.get(a);
              Kind<F, B> modifiedB = f.apply(b);
              return app.map(newB -> lens.set(newB, a), modifiedB);
            },
            source,
            app);
      }

      @Override
      public S modify(Function<B, B> f, S source) {
        return self.modify(a -> lens.modify(f, a), source);
      }
    };
  }

  /**
   * Composes this {@code Traversal<S, A>} with a {@code Prism<A, B>} to create a new {@code
   * Traversal<S, B>}.
   *
   * <p>This allows you to focus through multiple elements (via the Traversal) and then optionally
   * zoom into each element (via the Prism). Elements where the prism doesn't match are left
   * unchanged.
   *
   * <p>Example: If you have a traversal for all JSON values and a prism for string values,
   * composing them gives you a traversal for all string values in the JSON.
   *
   * @param prism The {@link Prism} to compose with.
   * @param <B> The type of the final focused parts.
   * @return A new, composed {@link Traversal}.
   */
  default <B extends @Nullable Object> Traversal<S, B> andThen(final Prism<A, B> prism) {
    Traversal<S, A> self = this;
    return new Traversal<>() {
      @Override
      public <F extends WitnessArity<TypeArity.Unary>> Kind<F, S> modifyF(
          Function<B, Kind<F, B>> f, S source, Applicative<F> app) {
        return self.modifyF(a -> prism.modifyF(f, a, app), source, app);
      }

      @Override
      public S modify(Function<B, B> f, S source) {
        return self.modify(
            a -> {
              Optional<@NonNull B> focus = prism.getOptional(a);
              return focus.isPresent() ? prism.build(f.apply(focus.get())) : a;
            },
            source);
      }
    };
  }

  /**
   * Composes this {@code Traversal<S, A>} with an {@code Affine<A, B>} to create a new {@code
   * Traversal<S, B>}.
   *
   * <p>This allows you to focus through multiple elements (via the Traversal) and then on the value
   * that may or may not be inside each one (via the Affine). An element where the affine finds
   * nothing is left unchanged, exactly as the affine's own {@link Affine#modifyF modifyF} leaves
   * it.
   *
   * <p>Example: If you have a traversal for all users in a list and an affine for each user's
   * optional nickname, composing them gives you a traversal for every nickname that is present.
   *
   * @param affine The {@link Affine} to compose with.
   * @param <B> The type of the final focused parts.
   * @return A new, composed {@link Traversal}.
   */
  default <B extends @Nullable Object> Traversal<S, B> andThen(final Affine<A, B> affine) {
    Traversal<S, A> self = this;
    return new Traversal<>() {
      @Override
      public <F extends WitnessArity<TypeArity.Unary>> Kind<F, S> modifyF(
          Function<B, Kind<F, B>> f, S source, Applicative<F> app) {
        return self.modifyF(a -> affine.modifyF(f, a, app), source, app);
      }

      @Override
      public S modify(Function<B, B> f, S source) {
        return self.modify(
            a -> {
              Optional<@NonNull B> focus = affine.getOptional(a);
              return focus.isPresent() ? affine.set(f.apply(focus.get()), a) : a;
            },
            source);
      }
    };
  }

  /**
   * Composes this {@code Traversal<S, A>} with an {@code Iso<A, B>} to create a new {@code
   * Traversal<S, B>}.
   *
   * <p>This allows you to focus through multiple elements (via the Traversal) and then see each one
   * in another representation (via the Iso). Each modified value is converted back with {@link
   * Iso#reverseGet}, so the traversal still focuses on exactly the elements it did before.
   *
   * <p>Example: If you have a traversal for all user ids in a list and an iso from a {@code UserId}
   * wrapper to its raw {@code long}, composing them gives you a traversal for every raw id.
   *
   * @param iso The {@link Iso} to compose with.
   * @param <B> The type of the final focused parts.
   * @return A new, composed {@link Traversal}.
   */
  default <B extends @Nullable Object> Traversal<S, B> andThen(final Iso<A, B> iso) {
    Traversal<S, A> self = this;
    return new Traversal<>() {
      @Override
      public <F extends WitnessArity<TypeArity.Unary>> Kind<F, S> modifyF(
          Function<B, Kind<F, B>> f, S source, Applicative<F> app) {
        return self.modifyF(a -> iso.modifyF(f, a, app), source, app);
      }

      @Override
      public S modify(Function<B, B> f, S source) {
        return self.modify(a -> iso.reverseGet(f.apply(iso.get(a))), source);
      }
    };
  }

  /**
   * Branch between two modification strategies based on a predicate. Each focused element is tested
   * first, and only the branch the predicate picks is applied to it, so a branch may assume the
   * condition it is guarded by.
   *
   * <p>Example:
   *
   * <pre>{@code
   * // Different validation for different user types
   * Kind<F, Users> result = traversal.branch(
   *   User::isAdmin,
   *   user -> strictAdminValidation(user),
   *   user -> basicUserValidation(user),
   *   users,
   *   selective
   * );
   * }</pre>
   *
   * @param predicate Predicate to determine which branch to take
   * @param thenBranch Function to apply when predicate is true
   * @param elseBranch Function to apply when predicate is false
   * @param source The source structure
   * @param selective The Selective instance
   * @param <F> The effect type
   * @return The modified structure wrapped in the effect
   */
  default <F extends WitnessArity<TypeArity.Unary>> Kind<F, S> branch(
      Predicate<? super A> predicate,
      Function<A, Kind<F, A>> thenBranch,
      Function<A, Kind<F, A>> elseBranch,
      S source,
      Selective<F> selective) {
    return this.modifyF(
        a -> predicate.test(a) ? thenBranch.apply(a) : elseBranch.apply(a), source, selective);
  }

  /**
   * Apply a function only when a condition is met, otherwise leave unchanged. Each focused element
   * is tested first: {@code f} is called only for the elements the predicate accepts, and the rest
   * are kept as they are with no effect. This is useful for performing effects only on elements
   * that need processing.
   *
   * <p>Example:
   *
   * <pre>{@code
   * // Only update stale cache entries
   * Kind<F, Cache> result = traversal.modifyWhen(
   *   CacheEntry::isStale,
   *   entry -> refreshFromSource(entry),
   *   cache,
   *   selective
   * );
   * }</pre>
   *
   * @param shouldModify Predicate to test if modification is needed
   * @param f Function to apply when modification is needed
   * @param source The source structure
   * @param selective The Selective instance
   * @param <F> The effect type
   * @return The modified structure wrapped in the effect
   */
  default <F extends WitnessArity<TypeArity.Unary>> Kind<F, S> modifyWhen(
      Predicate<? super A> shouldModify,
      Function<A, Kind<F, A>> f,
      S source,
      Selective<F> selective) {
    return this.modifyF(
        a -> shouldModify.test(a) ? f.apply(a) : selective.of(a), source, selective);
  }

  /**
   * Creates a new {@code Traversal} that only focuses on elements matching the given predicate.
   *
   * <p>This is a composable filtering combinator that enables declarative filtering as part of
   * optic composition. Elements that don't match the predicate are preserved unchanged in the
   * structure during modifications, but are excluded from queries like {@code getAll}.
   *
   * <p>{@code modifyF} keeps an element it passes over by lifting it with the applicative's {@code
   * of}. So under an applicative whose {@code of} refuses null, such as {@code Either}'s, {@code
   * Try}'s or {@code Validated}'s, a null element the predicate passes over throws. {@code
   * TraversalExtensions.modifyAllEither} and its siblings run in one pass that keeps such an
   * element as it is.
   *
   * <p>Example:
   *
   * <pre>{@code
   * // Create a traversal for all users
   * Traversal<List<User>, User> allUsers = Traversals.forList();
   *
   * // Filter to only active users
   * Traversal<List<User>, User> activeUsers = allUsers.filtered(User::isActive);
   *
   * // Compose further to get their names
   * Traversal<List<User>, String> activeUserNames =
   *     activeUsers.andThen(userNameLens.asTraversal());
   *
   * // Usage:
   * List<String> names = Traversals.getAll(activeUserNames, users);
   * // Returns only names of active users
   *
   * List<User> modified = Traversals.modify(activeUsers, User::grantBonus, users);
   * // Grants bonus only to active users, inactive users preserved unchanged
   * }</pre>
   *
   * @param predicate The predicate to filter elements by
   * @return A new {@code Traversal} that only focuses on matching elements
   */
  default Traversal<S, A> filtered(Predicate<? super A> predicate) {
    Traversal<S, A> self = this;
    return new Traversal<>() {
      @Override
      public <F extends WitnessArity<TypeArity.Unary>> Kind<F, S> modifyF(
          Function<A, Kind<F, A>> f, S source, Applicative<F> applicative) {
        // Apply f only to matching elements, leave others unchanged
        Function<A, Kind<F, A>> conditionalF =
            a -> predicate.test(a) ? f.apply(a) : applicative.of(a);
        return self.modifyF(conditionalF, source, applicative);
      }

      @Override
      public S modify(Function<A, A> f, S source) {
        return self.modify(a -> predicate.test(a) ? f.apply(a) : a, source);
      }
    };
  }

  /**
   * Creates a new {@code Traversal} that only focuses on elements where a nested query satisfies
   * the given predicate.
   *
   * <p>This advanced filtering combinator allows filtering based on properties accessed through
   * another optic (Fold), enabling queries like "all users who have at least one expensive order".
   * As with {@link #filtered(Predicate)}, an element passed over is lifted with the applicative's
   * {@code of}, so a null one throws where {@code of} refuses null.
   *
   * <p>Example:
   *
   * <pre>{@code
   * // Traversal for all users
   * Traversal<List<User>, User> allUsers = Traversals.forList();
   *
   * // Fold from User to their order totals
   * Fold<User, Integer> orderTotals = userOrdersFold.andThen(orderTotalFold);
   *
   * // Filter to users who have any order over $100
   * Traversal<List<User>, User> bigSpenders =
   *     allUsers.filterBy(orderTotals, total -> total > 100);
   *
   * // Get all big spenders
   * List<User> spenders = Traversals.getAll(bigSpenders, users);
   * }</pre>
   *
   * @param query The {@link Fold} to query each focused element
   * @param predicate The predicate to test the queried values
   * @param <B> The type of values queried by the Fold
   * @return A new {@code Traversal} that only focuses on elements where the query matches
   */
  default <B extends @Nullable Object> Traversal<S, A> filterBy(
      Fold<A, B> query, Predicate<? super B> predicate) {
    Traversal<S, A> self = this;
    return new Traversal<>() {
      @Override
      public <F extends WitnessArity<TypeArity.Unary>> Kind<F, S> modifyF(
          Function<A, Kind<F, A>> f, S source, Applicative<F> applicative) {
        Function<A, Kind<F, A>> conditionalF =
            a -> query.exists(predicate, a) ? f.apply(a) : applicative.of(a);
        return self.modifyF(conditionalF, source, applicative);
      }

      @Override
      public S modify(Function<A, A> f, S source) {
        return self.modify(a -> query.exists(predicate, a) ? f.apply(a) : a, source);
      }
    };
  }
}
