// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.optics;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;

import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import org.higherkindedj.hkt.Applicative;
import org.higherkindedj.hkt.Kind;
import org.higherkindedj.hkt.TypeArity;
import org.higherkindedj.hkt.WitnessArity;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

@DisplayName("IdForTraversal and Traversal.modify defaults and composites")
class IdForTraversalTest {

  record Box<T>(T value) {}

  record Pair(String first, String second) {}

  private static <A> Traversal<List<A>, A> directOnlyList() {
    return new Traversal<>() {
      @Override
      public <F extends WitnessArity<TypeArity.Unary>> Kind<F, List<A>> modifyF(
          Function<A, Kind<F, A>> f, List<A> source, Applicative<F> app) {
        throw new AssertionError("Composite fell back to modifyF");
      }

      @Override
      public List<A> modify(Function<A, A> f, List<A> source) {
        return source.stream().map(f).toList();
      }
    };
  }

  @Nested
  @DisplayName("IdForTraversal applicative")
  class ApplicativeTests {

    @Test
    @DisplayName("of wraps non-null and null values")
    void ofWrapsValues() {
      assertThat(IdForTraversal.narrow(IdForTraversal.APPLICATIVE.of("a")).value()).isEqualTo("a");
      assertThat(IdForTraversal.narrow(IdForTraversal.APPLICATIVE.of(null)).value()).isNull();
    }

    @Test
    @DisplayName("map applies the function to the wrapped value")
    void mapAppliesFunction() {
      Kind<IdForTraversal.Witness, String> result =
          IdForTraversal.APPLICATIVE.map(String::toUpperCase, new IdForTraversal<>("hello"));

      assertThat(IdForTraversal.narrow(result).value()).isEqualTo("HELLO");
    }

    @Test
    @DisplayName("ap applies a wrapped function to a wrapped value")
    void apAppliesWrappedFunction() {
      Kind<IdForTraversal.Witness, Function<String, Integer>> ff =
          new IdForTraversal<>(String::length);
      Kind<IdForTraversal.Witness, String> fa = new IdForTraversal<>("hello");

      assertThat(IdForTraversal.narrow(IdForTraversal.APPLICATIVE.ap(ff, fa)).value()).isEqualTo(5);
    }

    @Test
    @DisplayName("narrow rejects null")
    @SuppressWarnings("DataFlowIssue") // null is passed deliberately to verify rejection
    void narrowRejectsNull() {
      assertThatNullPointerException().isThrownBy(() -> IdForTraversal.narrow(null));
    }
  }

  @Nested
  @DisplayName("Traversal default modify and composite overrides")
  class CompositeOverrides {

    @Test
    @DisplayName("default modify runs modifyF through IdForTraversal")
    void defaultModifyUsesIdForTraversal() {
      Traversal<Pair, String> pairTraversal =
          new Traversal<>() {
            @Override
            public <F extends WitnessArity<TypeArity.Unary>> Kind<F, Pair> modifyF(
                Function<String, Kind<F, String>> f, Pair source, Applicative<F> app) {
              return app.map2(f.apply(source.first()), f.apply(source.second()), Pair::new);
            }
          };

      assertThat(pairTraversal.modify(String::toUpperCase, new Pair("a", "b")))
          .isEqualTo(new Pair("A", "B"));
    }

    @Test
    @DisplayName("every composite in hkj-api overrides modify without falling back to modifyF")
    void allApiCompositesUseDirectModify() {
      Lens<Box<String>, String> boxLens = Lens.of(Box::value, (_, v) -> new Box<>(v));
      Lens<Box<List<String>>, List<String>> boxListLens =
          Lens.of(Box::value, (_, v) -> new Box<>(v));
      Prism<Optional<String>, String> someStr = Prism.of(o -> o, Optional::of);
      Prism<Optional<List<String>>, List<String>> someList = Prism.of(o -> o, Optional::of);
      Affine<Optional<String>, String> someAffine =
          Affine.of(o -> o, (o, v) -> o.isPresent() ? Optional.of(v) : o);
      Affine<Optional<List<String>>, List<String>> someListAffine =
          Affine.of(o -> o, (o, v) -> o.isPresent() ? Optional.of(v) : o);
      Iso<Box<String>, String> boxIso = Iso.of(Box::value, Box::new);
      Iso<Box<List<String>>, List<String>> boxListIso = Iso.of(Box::value, Box::new);
      Fold<String, Integer> lengthFold = Fold.of(s -> List.of(s.length()));

      assertThat(
              IdForTraversalTest.<List<String>>directOnlyList()
                  .andThen(directOnlyList())
                  .modify(String::toUpperCase, List.of(List.of("a"))))
          .containsExactly(List.of("A"));
      assertThat(
              IdForTraversalTest.<Box<String>>directOnlyList()
                  .andThen(boxLens)
                  .modify(String::toUpperCase, List.of(new Box<>("a"))))
          .containsExactly(new Box<>("A"));
      assertThat(
              IdForTraversalTest.<Optional<String>>directOnlyList()
                  .andThen(someStr)
                  .modify(String::toUpperCase, List.of(Optional.of("a"), Optional.empty())))
          .containsExactly(Optional.of("A"), Optional.empty());
      assertThat(
              IdForTraversalTest.<Optional<String>>directOnlyList()
                  .andThen(someAffine)
                  .modify(String::toUpperCase, List.of(Optional.of("a"), Optional.empty())))
          .containsExactly(Optional.of("A"), Optional.empty());
      assertThat(
              IdForTraversalTest.<Box<String>>directOnlyList()
                  .andThen(boxIso)
                  .modify(String::toUpperCase, List.of(new Box<>("a"))))
          .containsExactly(new Box<>("A"));
      assertThat(
              IdForTraversalTest.<String>directOnlyList()
                  .filtered(s -> s.length() > 1)
                  .modify(String::toUpperCase, List.of("a", "bb")))
          .containsExactly("a", "BB");
      assertThat(
              IdForTraversalTest.<String>directOnlyList()
                  .filterBy(lengthFold, len -> len > 1)
                  .modify(String::toUpperCase, List.of("a", "bb")))
          .containsExactly("a", "BB");

      assertThat(
              boxListLens
                  .andThen(directOnlyList())
                  .modify(String::toUpperCase, new Box<>(List.of("a"))))
          .isEqualTo(new Box<>(List.of("A")));
      assertThat(
              someList
                  .andThen(directOnlyList())
                  .modify(String::toUpperCase, Optional.of(List.of("a"))))
          .contains(List.of("A"));
      assertThat(someList.andThen(directOnlyList()).modify(String::toUpperCase, Optional.empty()))
          .isEmpty();
      assertThat(
              someListAffine
                  .andThen(directOnlyList())
                  .modify(String::toUpperCase, Optional.of(List.of("a"))))
          .contains(List.of("A"));
      assertThat(
              someListAffine
                  .andThen(directOnlyList())
                  .modify(String::toUpperCase, Optional.empty()))
          .isEmpty();
      assertThat(
              boxListIso
                  .andThen(directOnlyList())
                  .modify(String::toUpperCase, new Box<>(List.of("a"))))
          .isEqualTo(new Box<>(List.of("A")));
    }
  }
}
