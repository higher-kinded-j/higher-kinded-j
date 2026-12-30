// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.higherkindedj.hkt.either.EitherKindHelper.EITHER;
import static org.higherkindedj.hkt.either_t.EitherTKindHelper.EITHER_T;
import static org.higherkindedj.hkt.eitherorboth.EitherOrBothKindHelper.EITHER_OR_BOTH;
import static org.higherkindedj.hkt.instances.Witnesses.maybe;
import static org.higherkindedj.hkt.instances.Witnesses.optional;
import static org.higherkindedj.hkt.instances.Witnesses.try_;
import static org.higherkindedj.hkt.list.ListKindHelper.LIST;
import static org.higherkindedj.hkt.maybe.MaybeKindHelper.MAYBE;
import static org.higherkindedj.hkt.nonemptylist.NonEmptyListKindHelper.NON_EMPTY_LIST;
import static org.higherkindedj.hkt.optional.OptionalKindHelper.OPTIONAL;
import static org.higherkindedj.hkt.stream.StreamKindHelper.STREAM;
import static org.higherkindedj.hkt.trymonad.TryKindHelper.TRY;
import static org.higherkindedj.hkt.validated.ValidatedKindHelper.VALIDATED;
import static org.higherkindedj.hkt.vstream.VStreamKindHelper.VSTREAM;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.IntFunction;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.higherkindedj.hkt.either.Either;
import org.higherkindedj.hkt.either.EitherMonad;
import org.higherkindedj.hkt.either_t.EitherT;
import org.higherkindedj.hkt.either_t.EitherTMonad;
import org.higherkindedj.hkt.eitherorboth.EitherOrBoth;
import org.higherkindedj.hkt.eitherorboth.EitherOrBothMonad;
import org.higherkindedj.hkt.instances.Instances;
import org.higherkindedj.hkt.list.ListTraverse;
import org.higherkindedj.hkt.maybe.Maybe;
import org.higherkindedj.hkt.maybe.MaybeKind;
import org.higherkindedj.hkt.maybe.MaybeMonad;
import org.higherkindedj.hkt.nonemptylist.NonEmptyList;
import org.higherkindedj.hkt.nonemptylist.NonEmptyListTraverse;
import org.higherkindedj.hkt.stream.StreamTraverse;
import org.higherkindedj.hkt.trampoline.TrampolineUtils;
import org.higherkindedj.hkt.trymonad.Try;
import org.higherkindedj.hkt.trymonad.TryKind;
import org.higherkindedj.hkt.tuple.Tuple2;
import org.higherkindedj.hkt.validated.Validated;
import org.higherkindedj.hkt.vstream.VStream;
import org.higherkindedj.hkt.vstream.VStreamTraverse;
import org.higherkindedj.optics.each.EachInstances;
import org.higherkindedj.optics.each.VStreamTraversals;
import org.higherkindedj.optics.extensions.StreamTraversal;
import org.higherkindedj.optics.fetch.FetchOptics;
import org.higherkindedj.optics.util.IndexedTraversals;
import org.higherkindedj.optics.util.Traversals;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * Checks when a traversal runs its function, for the traversals that join their effects with {@link
 * Applicative#map2Lazy}, themselves or through another, and every instance that overrides it,
 * beside three that do not stop.
 *
 * <p>The last element always fails as well as the one under test, so a result shows which failure
 * is kept, or that both are.
 */
@DisplayName("A traversal runs its function up to the first failure its applicative can stop at")
class TraverseStopsAtFailureTest {

  private static final int SIZE = 7;

  /** The traversals, each as a function from a list to an effect of a list. */
  private enum Traversal {
    LIST_TRAVERSE {
      @Override
      <G extends WitnessArity<TypeArity.Unary>> Kind<G, List<Integer>> run(
          Applicative<G> applicative, Function<Integer, Kind<G, Integer>> f, List<Integer> in) {
        return applicative.map(
            LIST::narrow, ListTraverse.INSTANCE.traverse(applicative, f, LIST.widen(in)));
      }
    },
    STREAM_TRAVERSE {
      @Override
      <G extends WitnessArity<TypeArity.Unary>> Kind<G, List<Integer>> run(
          Applicative<G> applicative, Function<Integer, Kind<G, Integer>> f, List<Integer> in) {
        return applicative.map(
            stream -> STREAM.narrow(stream).toList(),
            StreamTraverse.INSTANCE.traverse(applicative, f, STREAM.widen(in.stream())));
      }
    },
    VSTREAM_TRAVERSE {
      @Override
      <G extends WitnessArity<TypeArity.Unary>> Kind<G, List<Integer>> run(
          Applicative<G> applicative, Function<Integer, Kind<G, Integer>> f, List<Integer> in) {
        return applicative.map(
            stream -> VSTREAM.narrow(stream).toList().run(),
            VStreamTraverse.INSTANCE.traverse(applicative, f, VSTREAM.widen(VStream.fromList(in))));
      }
    },
    NON_EMPTY_LIST_TRAVERSE {
      @Override
      <G extends WitnessArity<TypeArity.Unary>> Kind<G, List<Integer>> run(
          Applicative<G> applicative, Function<Integer, Kind<G, Integer>> f, List<Integer> in) {
        NonEmptyList<Integer> elements = NonEmptyList.of(in.getFirst(), in.subList(1, in.size()));
        return applicative.map(
            nel -> {
              NonEmptyList<Integer> out = NON_EMPTY_LIST.narrow(nel);
              return Stream.concat(Stream.of(out.head()), out.tail().stream()).toList();
            },
            NonEmptyListTraverse.INSTANCE.traverse(applicative, f, NON_EMPTY_LIST.widen(elements)));
      }
    },
    FETCH_EACH {
      @Override
      <G extends WitnessArity<TypeArity.Unary>> Kind<G, List<Integer>> run(
          Applicative<G> applicative, Function<Integer, Kind<G, Integer>> f, List<Integer> in) {
        return FetchOptics.<List<Integer>, List<Integer>, Integer, Integer>fetchEach(
                Function.identity(), (_, out) -> List.copyOf(out))
            .modifyF(f, in, applicative);
      }
    },
    TRAVERSE_LIST_STACK_SAFE {
      @Override
      <G extends WitnessArity<TypeArity.Unary>> Kind<G, List<Integer>> run(
          Applicative<G> applicative, Function<Integer, Kind<G, Integer>> f, List<Integer> in) {
        return TrampolineUtils.traverseListStackSafe(in, f, applicative);
      }
    },
    TRAVERSE_TUPLE_2_BOTH {
      @Override
      <G extends WitnessArity<TypeArity.Unary>> Kind<G, List<Integer>> run(
          Applicative<G> applicative, Function<Integer, Kind<G, Integer>> f, List<Integer> in) {
        return applicative.map(
            pair -> List.of(pair._1(), pair._2()),
            Traversals.traverseTuple2Both(new Tuple2<>(in.get(0), in.get(1)), f, applicative));
      }

      @Override
      int size() {
        return 2;
      }
    },
    TRAVERSE_LIST {
      @Override
      <G extends WitnessArity<TypeArity.Unary>> Kind<G, List<Integer>> run(
          Applicative<G> applicative, Function<Integer, Kind<G, Integer>> f, List<Integer> in) {
        return Traversals.traverseList(in, f, applicative);
      }
    },
    INDEXED_FOR_LIST {
      @Override
      <G extends WitnessArity<TypeArity.Unary>> Kind<G, List<Integer>> run(
          Applicative<G> applicative, Function<Integer, Kind<G, Integer>> f, List<Integer> in) {
        return IndexedTraversals.<Integer>forList()
            .imodifyF((index, i) -> f.apply(checkedIndex(index, i)), in, applicative);
      }
    },
    INDEXED_FOR_MAP {
      @Override
      <G extends WitnessArity<TypeArity.Unary>> Kind<G, List<Integer>> run(
          Applicative<G> applicative, Function<Integer, Kind<G, Integer>> f, List<Integer> in) {
        Map<Integer, Integer> source = new LinkedHashMap<>();
        in.forEach(i -> source.put(i, i));
        return applicative.map(
            map -> List.copyOf(map.values()),
            IndexedTraversals.<Integer, Integer>forMap()
                .imodifyF((key, i) -> f.apply(checkedIndex(key, i)), source, applicative));
      }
    },
    INDEXED_ARRAY {
      @Override
      <G extends WitnessArity<TypeArity.Unary>> Kind<G, List<Integer>> run(
          Applicative<G> applicative, Function<Integer, Kind<G, Integer>> f, List<Integer> in) {
        return applicative.map(
            List::of,
            EachInstances.<Integer>arrayEach()
                .indexedTraversal()
                .imodifyF(
                    (index, i) -> f.apply(checkedIndex(index, i)),
                    in.toArray(Integer[]::new),
                    applicative));
      }
    },
    STRING_CHARS {
      @Override
      <G extends WitnessArity<TypeArity.Unary>> Kind<G, List<Integer>> run(
          Applicative<G> applicative, Function<Integer, Kind<G, Integer>> f, List<Integer> in) {
        return applicative.map(
            Traversal::digits,
            EachInstances.stringCharsEach()
                .each()
                .modifyF(
                    c -> applicative.map(Traversal::digit, f.apply(Character.digit(c, 10))),
                    text(in),
                    applicative));
      }
    },
    INDEXED_STRING_CHARS {
      @Override
      <G extends WitnessArity<TypeArity.Unary>> Kind<G, List<Integer>> run(
          Applicative<G> applicative, Function<Integer, Kind<G, Integer>> f, List<Integer> in) {
        return applicative.map(
            Traversal::digits,
            EachInstances.stringCharsEach()
                .indexedTraversal()
                .imodifyF(
                    (index, c) ->
                        applicative.map(
                            Traversal::digit, f.apply(checkedIndex(index, Character.digit(c, 10)))),
                    text(in),
                    applicative));
      }
    },
    FOR_VSTREAM {
      @Override
      <G extends WitnessArity<TypeArity.Unary>> Kind<G, List<Integer>> run(
          Applicative<G> applicative, Function<Integer, Kind<G, Integer>> f, List<Integer> in) {
        return applicative.map(
            stream -> stream.toList().run(),
            VStreamTraversals.<Integer>forVStream().modifyF(f, VStream.fromList(in), applicative));
      }
    },
    STREAM_TRAVERSAL_TO_TRAVERSAL {
      @Override
      <G extends WitnessArity<TypeArity.Unary>> Kind<G, List<Integer>> run(
          Applicative<G> applicative, Function<Integer, Kind<G, Integer>> f, List<Integer> in) {
        return StreamTraversal.<Integer>forList().toTraversal().modifyF(f, in, applicative);
      }
    };

    /** The element, which each source holds at the index or key of the same number. */
    private static int checkedIndex(int index, int element) {
      assertThat(index).isEqualTo(element);
      return element;
    }

    private static String text(List<Integer> digits) {
      return digits.stream().map(String::valueOf).collect(Collectors.joining());
    }

    private static List<Integer> digits(String text) {
      return text.chars().mapToObj(c -> Character.digit(c, 10)).toList();
    }

    private static char digit(int i) {
      return Character.forDigit(i, 10);
    }

    abstract <G extends WitnessArity<TypeArity.Unary>> Kind<G, List<Integer>> run(
        Applicative<G> applicative, Function<Integer, Kind<G, Integer>> f, List<Integer> in);

    int size() {
      return SIZE;
    }
  }

  /**
   * An applicative to traverse under.
   *
   * @param name the name shown for a test
   * @param applicative the instance
   * @param failure the effect of an element that fails
   * @param unwrap gives a value that {@code equals} can compare
   * @param stops whether a traversal stops at the failure
   */
  private record Effect<G extends WitnessArity<TypeArity.Unary>>(
      String name,
      Applicative<G> applicative,
      IntFunction<Kind<G, Integer>> failure,
      Function<Kind<G, ?>, Object> unwrap,
      boolean stops) {

    @Override
    public String toString() {
      return name;
    }
  }

  private static final RuntimeException[] FAILURES =
      IntStream.range(0, SIZE)
          .mapToObj(i -> new RuntimeException("e" + i))
          .toArray(RuntimeException[]::new);

  /** The five instances that override {@code map2Lazy}, with a failure each stops at. */
  static Stream<Effect<?>> stopping() {
    return Stream.of(
        new Effect<>(
            "Either",
            EitherMonad.<String>instance(),
            i -> EITHER.widen(Either.left("e" + i)),
            EITHER::narrow,
            true),
        new Effect<>(
            "Maybe",
            Instances.monadError(maybe()),
            _ -> MAYBE.widen(Maybe.nothing()),
            MAYBE::narrow,
            true),
        new Effect<>(
            "Optional",
            Instances.monadError(optional()),
            _ -> OPTIONAL.widen(Optional.empty()),
            OPTIONAL::narrow,
            true),
        new Effect<>(
            "Try",
            Instances.monadError(try_()),
            i -> TRY.widen(Try.failure(FAILURES[i])),
            TRY::narrow,
            true),
        new Effect<>(
            "EitherOrBoth with a Left",
            EitherOrBothMonad.instance(Semigroups.<String>list()),
            i -> EITHER_OR_BOTH.widen(EitherOrBoth.left(List.of("e" + i))),
            EITHER_OR_BOTH::narrow,
            true));
  }

  /** Failures that do not stop a traversal. */
  static Stream<Effect<?>> continuing() {
    return Stream.of(
        new Effect<>(
            "EitherOrBoth with a Both",
            EitherOrBothMonad.instance(Semigroups.<String>list()),
            i -> EITHER_OR_BOTH.widen(EitherOrBoth.both(List.of("e" + i), i)),
            EITHER_OR_BOTH::narrow,
            false),
        new Effect<>(
            "Validated",
            Instances.validated(Semigroups.<String>list()),
            i -> VALIDATED.widen(Validated.invalid(List.of("e" + i))),
            VALIDATED::narrow,
            false),
        new Effect<>(
            "EitherT over Maybe",
            new EitherTMonad<MaybeKind.Witness, String>(MaybeMonad.INSTANCE),
            i -> EITHER_T.widen(EitherT.left(MaybeMonad.INSTANCE, "e" + i)),
            kind -> MAYBE.narrow(EITHER_T.narrow(kind).value()),
            false));
  }

  static Stream<Arguments> traversalsAndEffects() {
    return Stream.of(Traversal.values())
        .flatMap(
            traversal ->
                Stream.concat(stopping(), continuing())
                    .flatMap(
                        effect ->
                            IntStream.of(0, traversal.size() / 2, traversal.size() - 1)
                                .distinct()
                                .mapToObj(at -> Arguments.of(traversal, effect, at))));
  }

  @ParameterizedTest(name = "{0} under {1}, failing at {2}")
  @MethodSource("traversalsAndEffects")
  @DisplayName("f runs in order, up to the failure or on every element, and the result is map2's")
  void runsUpToTheFailure(Traversal traversal, Effect<?> effect, int failsAt) {
    checkCalls(traversal, effect, failsAt);
  }

  private static <G extends WitnessArity<TypeArity.Unary>> void checkCalls(
      Traversal traversal, Effect<G> effect, int failsAt) {
    int last = traversal.size() - 1;
    List<Integer> elements = IntStream.rangeClosed(0, last).boxed().toList();
    List<Integer> calls = new ArrayList<>();
    Function<Integer, Kind<G, Integer>> f =
        i -> i == failsAt || i == last ? effect.failure.apply(i) : effect.applicative.of(i);

    Kind<G, List<Integer>> result =
        traversal.run(
            effect.applicative,
            i -> {
              calls.add(i);
              return f.apply(i);
            },
            elements);

    assertThat(calls).isEqualTo(effect.stops ? elements.subList(0, failsAt + 1) : elements);
    assertThat(effect.unwrap.apply(result))
        .isEqualTo(effect.unwrap.apply(joinedWithMap2(effect.applicative, f, elements)));
  }

  /** The traversal with {@code map2} alone: every effect is built before any are joined. */
  private static <G extends WitnessArity<TypeArity.Unary>> Kind<G, List<Integer>> joinedWithMap2(
      Applicative<G> applicative, Function<Integer, Kind<G, Integer>> f, List<Integer> elements) {
    Kind<G, List<Integer>> result = applicative.of(List.of());
    for (Kind<G, Integer> next : elements.stream().map(f).toList()) {
      result =
          applicative.map2(
              result, next, (list, i) -> Stream.concat(list.stream(), Stream.of(i)).toList());
    }
    return result;
  }

  @ParameterizedTest
  @EnumSource(Traversal.class)
  @DisplayName("an f that throws is thrown out of the traversal under Try, not made a Failure")
  void throwingFunctionIsThrownUnderTry(Traversal traversal) {
    RuntimeException boom = new RuntimeException("boom");
    Applicative<TryKind.Witness> applicative = Instances.monadError(try_());
    assertThatThrownBy(
            () ->
                traversal.run(
                    applicative,
                    i -> {
                      if (i == 1) {
                        throw boom;
                      }
                      return applicative.of(i);
                    },
                    IntStream.range(0, traversal.size()).boxed().toList()))
        .isSameAs(boom);
  }

  @Nested
  @DisplayName("map2Lazy on a failure")
  class Map2LazyOnAFailure {

    private static final BiFunction<Integer, Integer, Integer> SUM = Integer::sum;

    @ParameterizedTest(name = "{0}")
    @MethodSource("org.higherkindedj.hkt.TraverseStopsAtFailureTest#stopping")
    @DisplayName("gives the failure without calling its supplier")
    void doesNotCallTheSupplier(Effect<?> effect) {
      checkSupplierNotCalled(effect);
    }

    private static <G extends WitnessArity<TypeArity.Unary>> void checkSupplierNotCalled(
        Effect<G> effect) {
      Kind<G, Integer> failure = effect.failure.apply(0);
      Supplier<Kind<G, Integer>> unused =
          () -> {
            throw new AssertionError("the supplier was called");
          };
      Kind<G, Integer> result = effect.applicative.map2Lazy(failure, unused, SUM);
      assertThat(effect.unwrap.apply(result)).isEqualTo(effect.unwrap.apply(failure));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("org.higherkindedj.hkt.TraverseStopsAtFailureTest#stopping")
    @DisplayName("still refuses a null supplier or function")
    void refusesNulls(Effect<?> effect) {
      checkNulls(effect);
    }

    private static <G extends WitnessArity<TypeArity.Unary>> void checkNulls(Effect<G> effect) {
      Applicative<G> applicative = effect.applicative;
      Kind<G, Integer> failure = effect.failure.apply(0);
      Supplier<Kind<G, Integer>> noSupplier = null;
      BiFunction<Integer, Integer, Integer> noFunction = null;
      assertThatNullPointerException()
          .isThrownBy(() -> applicative.map2Lazy(failure, noSupplier, SUM))
          .withMessage("fb for map2Lazy cannot be null");
      assertThatNullPointerException()
          .isThrownBy(() -> applicative.map2Lazy(failure, () -> failure, noFunction))
          .withMessage("combining function for map2Lazy cannot be null");
    }
  }
}
