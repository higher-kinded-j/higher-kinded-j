// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.test.contract;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiFunction;
import java.util.function.BiPredicate;
import java.util.function.Supplier;
import org.higherkindedj.hkt.Applicative;
import org.higherkindedj.hkt.Kind;
import org.higherkindedj.hkt.TypeArity;
import org.higherkindedj.hkt.WitnessArity;
import org.higherkindedj.hkt.laws.ApplicativeLaws;

/**
 * The {@code map2Lazy} checks the applicative, monad and monad-error contracts share.
 *
 * <p>The law is an {@link Category#OPERATIONS} check rather than a {@link Category#LAWS} one, and
 * the contracts ask for its equality up front, so that every instance with a contract is held to
 * it.
 */
final class Map2LazyChecks {

  private Map2LazyChecks() {}

  /** The {@link Category#OPERATIONS} checks: the law, and how often the supplier is called. */
  static <F extends WitnessArity<TypeArity.Unary>, A> List<Check> operations(
      Applicative<F> applicative,
      Kind<F, A> first,
      Kind<F, A> second,
      BiPredicate<Kind<F, ?>, Kind<F, ?>> equality) {
    BiFunction<A, A, List<A>> pair = Arrays::asList;
    return List.of(
        new Check(
            "map2Lazy gives what map2 gives",
            Category.OPERATIONS,
            () -> {
              ApplicativeLaws.assertLazyMap2(applicative, first, second, pair, equality);
              ApplicativeLaws.assertLazyMap2(applicative, second, first, pair, equality);
            }),
        new Check(
            "map2Lazy calls its supplier at most once",
            Category.OPERATIONS,
            () -> {
              AtomicInteger calls = new AtomicInteger();
              Kind<F, List<A>> result =
                  applicative.map2Lazy(
                      first,
                      () -> {
                        calls.incrementAndGet();
                        return second;
                      },
                      pair);
              // the equality runs a deferred container, which must not call the supplier again
              assertThat(equality.test(result, applicative.map2(first, second, pair))).isTrue();
              assertThat(calls).hasValueLessThanOrEqualTo(1);
            }));
  }

  /** The {@link Category#VALIDATIONS} check: null arguments, and a supplier that gives null. */
  static <F extends WitnessArity<TypeArity.Unary>, A> Check validations(
      Applicative<F> applicative, Kind<F, A> kind) {
    BiFunction<A, A, List<A>> pair = Arrays::asList;
    Supplier<Kind<F, A>> second = () -> kind;
    return new Check(
        "null-argument validations (map2Lazy)",
        Category.VALIDATIONS,
        () -> {
          ContractValidations.rejectsNull(() -> applicative.map2Lazy(null, second, pair));
          ContractValidations.rejectsNull(
              () -> applicative.map2Lazy(kind, (Supplier<Kind<F, A>>) null, pair));
          ContractValidations.rejectsNull(
              () -> applicative.map2Lazy(kind, second, (BiFunction<A, A, List<A>>) null));
          ContractValidations.rejectsNull(
              () -> applicative.map2Lazy(kind, (Supplier<Kind<F, A>>) () -> null, pair));
        });
  }
}
