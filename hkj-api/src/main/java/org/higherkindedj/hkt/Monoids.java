// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * A utility interface providing static factory methods for common {@link Monoid} instances.
 *
 * <p>A Monoid extends {@link Semigroup} with an identity element (`empty`), making it useful for
 * fold operations on potentially empty collections.
 */
public interface Monoids {

  /**
   * Returns a {@code Monoid} for {@link List}, where the combination is list concatenation and the
   * identity element is an empty list. Neither the empty list nor a combined one can be changed.
   *
   * @param <A> the element type of the list
   * @return a Monoid for list concatenation
   */
  static <A> Monoid<List<A>> list() {
    return new Monoid<List<A>>() {
      @Override
      public List<A> empty() {
        return Collections.emptyList();
      }

      @Override
      public List<A> combine(List<A> list1, List<A> list2) {
        List<A> combined = new ArrayList<>(list1);
        combined.addAll(list2);
        return Collections.unmodifiableList(combined);
      }

      @Override
      public List<A> combineAll(Iterable<List<A>> elements) {
        List<A> combined = new ArrayList<>();
        for (List<A> element : elements) {
          combined.addAll(element);
        }
        return Collections.unmodifiableList(combined);
      }
    };
  }

  /**
   * Returns a {@code Monoid} for {@link Set}, where the combination is set union and the identity
   * element is an empty set. Neither the empty set nor a combined one can be changed.
   *
   * @param <A> the element type of the set
   * @return a Monoid for set union
   */
  static <A> Monoid<Set<A>> set() {
    return new Monoid<Set<A>>() {
      @Override
      public Set<A> empty() {
        return Collections.emptySet();
      }

      @Override
      public Set<A> combine(Set<A> set1, Set<A> set2) {
        Set<A> combined = new HashSet<>(set1);
        combined.addAll(set2);
        return Collections.unmodifiableSet(combined);
      }

      @Override
      public Set<A> combineAll(Iterable<Set<A>> elements) {
        Set<A> combined = new HashSet<>();
        for (Set<A> element : elements) {
          combined.addAll(element);
        }
        return Collections.unmodifiableSet(combined);
      }
    };
  }

  /**
   * Returns a {@code Monoid} for {@link String}, where the combination is concatenation and the
   * identity element is an empty string.
   *
   * @return a Monoid for string concatenation
   */
  static Monoid<String> string() {
    return new Monoid<String>() {
      @Override
      public String empty() {
        return "";
      }

      @Override
      public String combine(String s1, String s2) {
        return s1 + s2;
      }

      @Override
      public String combineAll(Iterable<String> elements) {
        StringBuilder sb = new StringBuilder();
        for (String element : elements) {
          sb.append(element);
        }
        return sb.toString();
      }
    };
  }

  /**
   * Returns a {@code Monoid} for integer addition. Combination is `+`, identity is `0`.
   *
   * @return a Monoid for integer addition
   */
  static Monoid<Integer> integerAddition() {
    return new Monoid<Integer>() {
      @Override
      public Integer empty() {
        return 0;
      }

      @Override
      public Integer combine(Integer i1, Integer i2) {
        return i1 + i2;
      }
    };
  }

  /**
   * Returns a {@code Monoid} for integer multiplication. Combination is `*`, identity is `1`.
   *
   * @return a Monoid for integer multiplication
   */
  static Monoid<Integer> integerMultiplication() {
    return new Monoid<Integer>() {
      @Override
      public Integer empty() {
        return 1;
      }

      @Override
      public Integer combine(Integer i1, Integer i2) {
        return i1 * i2;
      }
    };
  }

  /**
   * Returns a {@code Monoid} for boolean conjunction ({@code &&}). Combination is {@code &&},
   * identity is {@code true}.
   *
   * @return a Monoid for boolean conjunction
   */
  static Monoid<Boolean> booleanAnd() {
    return new Monoid<Boolean>() {
      @Override
      public Boolean empty() {
        return true;
      }

      @Override
      public Boolean combine(Boolean b1, Boolean b2) {
        return b1 && b2;
      }
    };
  }

  /**
   * Returns a {@code Monoid} for boolean disjunction (`||`). Combination is `||`, identity is
   * `false`.
   *
   * @return a Monoid for boolean disjunction
   */
  static Monoid<Boolean> booleanOr() {
    return new Monoid<Boolean>() {
      @Override
      public Boolean empty() {
        return false;
      }

      @Override
      public Boolean combine(Boolean b1, Boolean b2) {
        return b1 || b2;
      }
    };
  }

  /**
   * Returns a {@code Monoid} for long addition. Combination is `+`, identity is `0L`.
   *
   * @return a Monoid for long addition
   */
  static Monoid<Long> longAddition() {
    return new Monoid<Long>() {
      @Override
      public Long empty() {
        return 0L;
      }

      @Override
      public Long combine(Long l1, Long l2) {
        return l1 + l2;
      }
    };
  }

  /**
   * Returns a {@code Monoid} for long multiplication. Combination is `*`, identity is `1L`.
   *
   * @return a Monoid for long multiplication
   */
  static Monoid<Long> longMultiplication() {
    return new Monoid<Long>() {
      @Override
      public Long empty() {
        return 1L;
      }

      @Override
      public Long combine(Long l1, Long l2) {
        return l1 * l2;
      }
    };
  }

  /**
   * Returns a {@code Monoid} for double addition. Combination is `+`, identity is `0.0`.
   *
   * <p>Addition on a {@code double} rounds, so grouping can change a sum: {@code (0.1 + 0.2) + 0.3}
   * is {@code 0.6000000000000001}, and {@code 0.1 + (0.2 + 0.3)} is {@code 0.6}. Adding {@code 0.0}
   * to {@code -0.0}, on either side, gives {@code 0.0}, which {@link Double#equals} holds different
   * from {@code -0.0}. So associativity holds only within rounding, and the identity laws only up
   * to the sign of zero. To total money, use {@link #bigDecimalAddition()}.
   *
   * @return a Monoid for double addition
   */
  static Monoid<Double> doubleAddition() {
    return new Monoid<Double>() {
      @Override
      public Double empty() {
        return 0.0;
      }

      @Override
      public Double combine(Double d1, Double d2) {
        return d1 + d2;
      }
    };
  }

  /**
   * Returns a {@code Monoid} for double multiplication. Combination is `*`, identity is `1.0`.
   *
   * <p>Multiplication on a {@code double} rounds, so grouping can change a product: {@code (0.1 *
   * 0.2) * 0.3} is {@code 0.006000000000000001}, and {@code 0.1 * (0.2 * 0.3)} is {@code 0.006}. So
   * associativity holds only within rounding.
   *
   * @return a Monoid for double multiplication
   */
  static Monoid<Double> doubleMultiplication() {
    return new Monoid<Double>() {
      @Override
      public Double empty() {
        return 1.0;
      }

      @Override
      public Double combine(Double d1, Double d2) {
        return d1 * d2;
      }
    };
  }

  /**
   * Returns a {@code Monoid} for {@link BigDecimal} addition. Combination is {@link
   * BigDecimal#add(BigDecimal) add}, identity is {@link BigDecimal#ZERO}.
   *
   * <p>Use it for money, where {@link #doubleAddition()} rounds: {@code 0.10} and {@code 0.20} sum
   * to exactly {@code 0.30}.
   *
   * <p>A sum keeps the larger scale of its two values, so prices with two decimal places total to a
   * value with two. By {@code equals}, then, {@code ZERO} is an identity for every value of scale
   * zero or more, which includes any price. Added to {@code ZERO}, a value of negative scale such
   * as {@code new BigDecimal("1E+3")} comes back as {@code 1000}: equal by {@code compareTo}, but
   * not by {@code equals}.
   *
   * <p>{@link Monoid#isEmpty isEmpty} is true for zero at any scale, so {@code 0.00} is empty,
   * although it does not equal {@code ZERO}.
   *
   * @return a Monoid for BigDecimal addition
   */
  static Monoid<BigDecimal> bigDecimalAddition() {
    return new Monoid<BigDecimal>() {
      @Override
      public BigDecimal empty() {
        return BigDecimal.ZERO;
      }

      @Override
      public BigDecimal combine(BigDecimal b1, BigDecimal b2) {
        return b1.add(b2);
      }

      @Override
      public boolean isEmpty(BigDecimal value) {
        return value.signum() == 0;
      }
    };
  }

  /**
   * Returns a {@code Monoid} for {@link Optional} that selects the first non-empty optional.
   *
   * <p>The combination takes the first optional if it is present, otherwise the second. The
   * identity is {@code Optional.empty()}.
   *
   * @param <A> The type contained in the optional.
   * @return A non-null {@code Monoid} for first-wins optional combination.
   */
  static <A> Monoid<Optional<A>> firstOptional() {
    return new Monoid<Optional<A>>() {
      @Override
      public Optional<A> empty() {
        return Optional.empty();
      }

      @Override
      public Optional<A> combine(Optional<A> opt1, Optional<A> opt2) {
        return opt1.isPresent() ? opt1 : opt2;
      }
    };
  }

  /**
   * Returns a {@code Monoid} for {@link Optional} that selects the last non-empty optional.
   *
   * <p>The combination takes the second optional if it is present, otherwise the first. The
   * identity is {@code Optional.empty()}.
   *
   * @param <A> The type contained in the optional.
   * @return A non-null {@code Monoid} for last-wins optional combination.
   */
  static <A> Monoid<Optional<A>> lastOptional() {
    return new Monoid<Optional<A>>() {
      @Override
      public Optional<A> empty() {
        return Optional.empty();
      }

      @Override
      public Optional<A> combine(Optional<A> opt1, Optional<A> opt2) {
        return opt2.isPresent() ? opt2 : opt1;
      }
    };
  }

  /**
   * Returns a {@code Monoid} for {@link Optional} that returns the maximum value according to the
   * given comparator.
   *
   * <p>The combination returns whichever optional contains the greater value, or the non-empty one
   * if only one is present. The identity is {@code Optional.empty()}.
   *
   * @param <A> The type contained in the optional.
   * @param comparator The comparator to use for determining the maximum value.
   * @return A non-null {@code Monoid} for maximum optional combination.
   * @throws NullPointerException if {@code comparator} is null.
   */
  static <A> Monoid<Optional<A>> maximum(final Comparator<A> comparator) {
    Objects.requireNonNull(comparator, "comparator must not be null");
    return new Monoid<Optional<A>>() {
      @Override
      public Optional<A> empty() {
        return Optional.empty();
      }

      @Override
      public Optional<A> combine(Optional<A> opt1, Optional<A> opt2) {
        if (opt1.isPresent() && opt2.isPresent()) {
          return comparator.compare(opt1.get(), opt2.get()) >= 0 ? opt1 : opt2;
        }
        return opt1.isPresent() ? opt1 : opt2;
      }
    };
  }

  /**
   * Returns a {@code Monoid} for {@link Optional} that returns the maximum value for comparable
   * types.
   *
   * <p>The combination returns whichever optional contains the greater value, or the non-empty one
   * if only one is present. The identity is {@code Optional.empty()}.
   *
   * @param <A> The comparable type contained in the optional.
   * @return A non-null {@code Monoid} for maximum optional combination.
   */
  static <A extends Comparable<? super A>> Monoid<Optional<A>> maximum() {
    return maximum(Comparator.<A>naturalOrder());
  }

  /**
   * Returns a {@code Monoid} for {@link Optional} that returns the minimum value according to the
   * given comparator.
   *
   * <p>The combination returns whichever optional contains the lesser value, or the non-empty one
   * if only one is present. The identity is {@code Optional.empty()}.
   *
   * @param <A> The type contained in the optional.
   * @param comparator The comparator to use for determining the minimum value.
   * @return A non-null {@code Monoid} for minimum optional combination.
   * @throws NullPointerException if {@code comparator} is null.
   */
  static <A> Monoid<Optional<A>> minimum(final Comparator<A> comparator) {
    Objects.requireNonNull(comparator, "comparator must not be null");
    return new Monoid<Optional<A>>() {
      @Override
      public Optional<A> empty() {
        return Optional.empty();
      }

      @Override
      public Optional<A> combine(Optional<A> opt1, Optional<A> opt2) {
        if (opt1.isPresent() && opt2.isPresent()) {
          return comparator.compare(opt1.get(), opt2.get()) <= 0 ? opt1 : opt2;
        }
        return opt1.isPresent() ? opt1 : opt2;
      }
    };
  }

  /**
   * Returns a {@code Monoid} for {@link Optional} that returns the minimum value for comparable
   * types.
   *
   * <p>The combination returns whichever optional contains the lesser value, or the non-empty one
   * if only one is present. The identity is {@code Optional.empty()}.
   *
   * @param <A> The comparable type contained in the optional.
   * @return A non-null {@code Monoid} for minimum optional combination.
   */
  static <A extends Comparable<? super A>> Monoid<Optional<A>> minimum() {
    return minimum(Comparator.<A>naturalOrder());
  }

  /**
   * Returns a {@code Monoid} for {@link Update}, where the combination is left-to-right function
   * composition and the identity element is {@link Update#identity()}.
   *
   * <p>{@code combine(f, g)} applies {@code f} first, then {@code g}. {@link
   * Monoid#combineAll(Iterable) combineAll} folds a collection of updates into a single update that
   * applies them all in order:
   *
   * <pre>{@code
   * Monoid<Update<Order>> m = Monoids.update();
   * Update<Order> all = m.combineAll(updates);
   * }</pre>
   *
   * <p>Each {@code combine} wraps the update before it, so a fold through {@code combine}, such as
   * {@code updates.stream().reduce(m.empty(), m::combine)}, applies through one nested call per
   * update, and a long enough chain overflows the stack. {@code combineAll} applies its updates in
   * a loop, so its stack depth does not grow with their number.
   *
   * <p>Known in functional-programming literature as the {@code Endo} monoid.
   *
   * <p>Note: updates are functions and compare by object identity, so {@link Monoid#isEmpty} cannot
   * detect a behaviourally do-nothing update — do not use it to skip pipeline stages.
   *
   * @param <S> the type of the value being updated
   * @return a Monoid for update composition
   */
  static <S> Monoid<Update<S>> update() {
    return new Monoid<Update<S>>() {
      @Override
      public Update<S> empty() {
        return Update.identity();
      }

      @Override
      public Update<S> combine(Update<S> u1, Update<S> u2) {
        return u1.andThen(u2);
      }

      @Override
      public Update<S> combineAll(Iterable<Update<S>> elements) {
        List<Update<S>> collected = new ArrayList<>();
        for (Update<S> update : elements) {
          collected.add(Objects.requireNonNull(update, "elements must not contain null"));
        }
        if (collected.isEmpty()) {
          return empty();
        }
        List<Update<S>> chain = List.copyOf(collected);
        return source -> {
          S result = source;
          for (Update<S> update : chain) {
            result = update.apply(result);
          }
          return result;
        };
      }
    };
  }
}
