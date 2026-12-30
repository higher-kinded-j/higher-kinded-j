// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.optics.indexed;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiFunction;
import java.util.function.Function;
import org.higherkindedj.hkt.Applicative;
import org.higherkindedj.hkt.Kind;
import org.higherkindedj.hkt.Monoid;
import org.higherkindedj.hkt.Monoids;
import org.higherkindedj.hkt.TypeArity;
import org.higherkindedj.hkt.WitnessArity;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

@DisplayName("ConstForIndexedFold")
class ConstForIndexedFoldTest {

  private final Monoid<String> stringMonoid = Monoids.string();
  private final Applicative<ConstForIndexedFold.Witness<String>> applicative =
      ConstForIndexedFold.applicative(stringMonoid);

  @Nested
  @DisplayName("Applicative: of, map and ap")
  class BasicOperations {

    @Test
    @DisplayName("of should return monoid empty regardless of input")
    void ofReturnsEmpty() {
      Kind<ConstForIndexedFold.Witness<String>, Integer> result = applicative.of(42);

      assertThat(ConstForIndexedFold.narrow(result).value()).isEqualTo("");
    }

    @Test
    @DisplayName("map should preserve accumulated value and ignore function")
    void mapPreservesValue() {
      Kind<ConstForIndexedFold.Witness<String>, Integer> fa =
          new ConstForIndexedFold<>("accumulated");

      Kind<ConstForIndexedFold.Witness<String>, String> result =
          applicative.map(
              i -> {
                throw new AssertionError("mapping function must not be invoked");
              },
              fa);

      assertThat(ConstForIndexedFold.narrow(result).value()).isEqualTo("accumulated");
    }

    @Test
    @DisplayName("ap should combine accumulated values using monoid")
    void apCombinesValues() {
      Kind<ConstForIndexedFold.Witness<String>, Function<Integer, Integer>> ff =
          new ConstForIndexedFold<>("hello");
      Kind<ConstForIndexedFold.Witness<String>, Integer> fa = new ConstForIndexedFold<>("world");

      Kind<ConstForIndexedFold.Witness<String>, Integer> result = applicative.ap(ff, fa);

      assertThat(ConstForIndexedFold.narrow(result).value()).isEqualTo("helloworld");
    }
  }

  @Nested
  @DisplayName("Applicative: map2 and map2Lazy")
  class Map2Tests {

    @Test
    @DisplayName("map2 should combine accumulated values directly without calling the combiner")
    void map2CombinesValues() {
      Kind<ConstForIndexedFold.Witness<String>, Integer> fa = new ConstForIndexedFold<>("foo");
      Kind<ConstForIndexedFold.Witness<String>, Integer> fb = new ConstForIndexedFold<>("bar");

      Kind<ConstForIndexedFold.Witness<String>, Integer> result =
          applicative.map2(
              fa,
              fb,
              (a, b) -> {
                throw new AssertionError("combining function must not be invoked");
              });

      assertThat(ConstForIndexedFold.narrow(result).value()).isEqualTo("foobar");
    }

    @Test
    @DisplayName("map2 should refuse null arguments")
    @SuppressWarnings("DataFlowIssue") // nulls passed deliberately to verify rejection
    void map2RefusesNulls() {
      Kind<ConstForIndexedFold.Witness<String>, Integer> fa = new ConstForIndexedFold<>("foo");

      assertThatNullPointerException().isThrownBy(() -> applicative.map2(null, fa, Integer::sum));
      assertThatNullPointerException().isThrownBy(() -> applicative.map2(fa, null, Integer::sum));
      assertThatNullPointerException()
          .isThrownBy(() -> applicative.map2(fa, fa, (BiFunction<Integer, Integer, Integer>) null));
    }

    @Test
    @DisplayName("map2Lazy should evaluate supplier once and combine directly without combiner")
    void map2LazyCombinesValues() {
      Kind<ConstForIndexedFold.Witness<String>, Integer> fa = new ConstForIndexedFold<>("foo");
      AtomicInteger supplied = new AtomicInteger();

      Kind<ConstForIndexedFold.Witness<String>, Integer> result =
          applicative.map2Lazy(
              fa,
              () -> {
                supplied.incrementAndGet();
                return new ConstForIndexedFold<>("bar");
              },
              (a, b) -> {
                throw new AssertionError("combining function must not be invoked");
              });

      assertThat(ConstForIndexedFold.narrow(result).value()).isEqualTo("foobar");
      assertThat(supplied.get()).isEqualTo(1);
    }

    @Test
    @DisplayName("map2Lazy should refuse null arguments and a supplier returning null")
    @SuppressWarnings("DataFlowIssue") // nulls passed deliberately to verify rejection
    void map2LazyRefusesNulls() {
      Kind<ConstForIndexedFold.Witness<String>, Integer> fa = new ConstForIndexedFold<>("foo");

      assertThatNullPointerException()
          .isThrownBy(() -> applicative.map2Lazy(null, () -> fa, Integer::sum));
      assertThatNullPointerException()
          .isThrownBy(() -> applicative.map2Lazy(fa, null, Integer::sum));
      assertThatNullPointerException().isThrownBy(() -> applicative.map2Lazy(fa, () -> fa, null));
      assertThatNullPointerException()
          .isThrownBy(() -> applicative.map2Lazy(fa, () -> null, Integer::sum));
    }
  }

  @Nested
  @DisplayName("A value is never null")
  class NeverNull {

    @Test
    @DisplayName("a null value is refused, naming the fold's function and monoid")
    @SuppressWarnings("DataFlowIssue") // null is passed deliberately to verify rejection
    void refusesNull() {
      assertThatNullPointerException()
          .isThrownBy(() -> new ConstForIndexedFold<String, Integer>(null))
          .withMessage("a fold's function and monoid must not give null");
    }
  }

  @Nested
  @DisplayName("IndexedTraversal.asIndexedFold() follows applicative join order")
  class ApplicativeOrderTests {

    @Test
    @DisplayName(
        "an indexed traversal that calls f from the back and joins from the front folds in join"
            + " order")
    void ifoldMapFollowsJoinOrderNotCallOrder() {
      List<String> callOrder = new ArrayList<>();
      IndexedTraversal<Integer, List<String>, String> backToFrontCalls =
          new IndexedTraversal<>() {
            @Override
            public <F extends WitnessArity<TypeArity.Unary>> Kind<F, List<String>> imodifyF(
                BiFunction<Integer, String, Kind<F, String>> f,
                List<String> source,
                Applicative<F> app) {
              // Call f from the back, then combine the effects from the front.
              Kind<F, String> fc = f.apply(2, source.get(2));
              Kind<F, String> fb = f.apply(1, source.get(1));
              Kind<F, String> fa = f.apply(0, source.get(0));
              return app.map3(fa, fb, fc, List::of);
            }
          };

      String folded =
          backToFrontCalls
              .asIndexedFold()
              .ifoldMap(
                  Monoids.string(),
                  (i, s) -> {
                    callOrder.add(i + ":" + s);
                    return i + ":" + s + ";";
                  },
                  List.of("a", "b", "c"));

      assertThat(callOrder).containsExactly("2:c", "1:b", "0:a");
      assertThat(folded).isEqualTo("0:a;1:b;2:c;");
    }
  }
}
