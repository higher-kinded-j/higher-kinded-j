// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.higherkindedj.hkt.either.EitherKindHelper.EITHER;
import static org.higherkindedj.hkt.id.IdKindHelper.ID;
import static org.higherkindedj.hkt.instances.Witnesses.either;
import static org.higherkindedj.hkt.instances.Witnesses.io;
import static org.higherkindedj.hkt.instances.Witnesses.state;
import static org.higherkindedj.hkt.io.IOKindHelper.IO_OP;
import static org.higherkindedj.hkt.list.ListKindHelper.LIST;
import static org.higherkindedj.hkt.state.StateKindHelper.STATE;
import static org.higherkindedj.hkt.validated.ValidatedKindHelper.VALIDATED;

import java.util.ArrayList;
import java.util.LinkedList;
import java.util.List;
import java.util.stream.IntStream;
import org.higherkindedj.hkt.Kind;
import org.higherkindedj.hkt.either.Either;
import org.higherkindedj.hkt.either.EitherKind;
import org.higherkindedj.hkt.id.Id;
import org.higherkindedj.hkt.id.IdKind;
import org.higherkindedj.hkt.id.IdMonad;
import org.higherkindedj.hkt.instances.Instances;
import org.higherkindedj.hkt.io.IO;
import org.higherkindedj.hkt.list.ListKind;
import org.higherkindedj.hkt.list.ListMonad;
import org.higherkindedj.hkt.state.State;
import org.higherkindedj.hkt.state.StateKind;
import org.higherkindedj.hkt.state.StateTuple;
import org.higherkindedj.hkt.test.fixtures.CopyCountingSemigroup;
import org.higherkindedj.hkt.validated.Validated;
import org.higherkindedj.hkt.validated.ValidatedKind;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

@DisplayName("BalancedTraverse")
class BalancedTraverseTest {

  private static final int RUN = BalancedTraverse.RUN;

  private static List<Integer> range(int size) {
    return IntStream.range(0, size).boxed().toList();
  }

  @Test
  @DisplayName("an empty list gives an unmodifiable empty list")
  void emptyListGivesUnmodifiableEmptyList() {
    Kind<IdKind.Witness, List<Integer>> result =
        BalancedTraverse.traverse(List.<Integer>of(), Id::of, IdMonad.instance());

    List<Integer> values = ID.narrow(result).value();
    assertThat(values).isEmpty();
    assertThatThrownBy(() -> values.add(1)).isInstanceOf(UnsupportedOperationException.class);
  }

  @ParameterizedTest(name = "{0} elements")
  @ValueSource(ints = {1, 2, 31, 32, 33, 64, 65, 97, 1_000})
  @DisplayName(
      "the results keep the elements' order, across run boundaries, in an unmodifiable list")
  void resultsKeepOrderAcrossRunBoundaries(int size) {
    Kind<IdKind.Witness, List<Integer>> result =
        BalancedTraverse.traverse(range(size), i -> Id.of(i * 10), IdMonad.instance());

    List<Integer> values = ID.narrow(result).value();
    assertThat(values).isEqualTo(range(size).stream().map(i -> i * 10).toList());
    assertThatThrownBy(() -> values.set(0, -1)).isInstanceOf(UnsupportedOperationException.class);
  }

  @ParameterizedTest(name = "{0} elements")
  @ValueSource(ints = {1, 32, 33, 100})
  @DisplayName("Validated gathers every error in element order")
  void validatedGathersEveryErrorInOrder(int size) {
    Kind<ValidatedKind.Witness<List<String>>, List<Integer>> result =
        BalancedTraverse.traverse(
            range(size),
            i ->
                VALIDATED.widen(
                    i % 3 == 0 ? Validated.invalid(List.of("e" + i)) : Validated.valid(i)),
            Instances.validated(new CopyCountingSemigroup<String>()));

    assertThat(VALIDATED.narrow(result).getError())
        .isEqualTo(range(size).stream().filter(i -> i % 3 == 0).map(i -> "e" + i).toList());
  }

  @Test
  @DisplayName(
      "5,000 failures copy fewer than 200,000 elements, where a left fold copies 12,502,499")
  void fiveThousandFailuresCopyFewElements() {
    CopyCountingSemigroup<String> errors = new CopyCountingSemigroup<>();

    BalancedTraverse.traverse(
        range(5_000),
        i -> VALIDATED.widen(Validated.<List<String>, Integer>invalid(List.of("e" + i))),
        Instances.validated(errors));

    // A tree of runs of 32 copies each error about 16 times inside its run and about log2(5,000 /
    // 32), so 8, times up the tree: about 120,000 in all
    assertThat(errors.copies()).isLessThan(200_000);
  }

  @Test
  @DisplayName("State runs the effects in element order, across run boundaries")
  void stateRunsEffectsInElementOrder() {
    Kind<StateKind.Witness<List<Integer>>, List<Integer>> result =
        BalancedTraverse.traverse(
            range(100),
            i ->
                STATE.widen(
                    State.<List<Integer>, Integer>of(
                        seen -> {
                          List<Integer> next = new ArrayList<>(seen);
                          next.add(i);
                          return new StateTuple<>(i, next);
                        })),
            Instances.monad(state()));

    StateTuple<List<Integer>, List<Integer>> run = STATE.runState(result, List.of());
    assertThat(run.state()).isEqualTo(range(100));
    assertThat(run.value()).isEqualTo(range(100));
  }

  @Test
  @DisplayName("the List applicative gives every combination, in a left fold's order")
  void listApplicativeGivesEveryCombinationInOrder() {
    // Elements 0 and 40 branch, in different runs; every other element has one value
    Kind<ListKind.Witness, List<Integer>> result =
        BalancedTraverse.traverse(
            range(41),
            i -> LIST.widen(i == 0 || i == 40 ? List.of(i, -i - 1) : List.of(i)),
            ListMonad.INSTANCE);

    List<List<Integer>> combinations = LIST.narrow(result);
    assertThat(combinations)
        .extracting(c -> List.of(c.get(0), c.get(40)))
        .containsExactly(List.of(0, 40), List.of(0, -41), List.of(-1, 40), List.of(-1, -41));
  }

  @Test
  @DisplayName("100,000 elements under IO run without overflowing, the effects in element order")
  void ioRunsManyElementsInOrder() {
    List<Integer> ran = new ArrayList<>();

    Kind<org.higherkindedj.hkt.io.IOKind.Witness, List<Integer>> result =
        BalancedTraverse.traverse(
            range(100_000),
            i ->
                IO_OP.widen(
                    IO.delay(
                        () -> {
                          ran.add(i);
                          return i;
                        })),
            Instances.monad(io()));

    assertThat(IO_OP.unsafeRunSync(result)).isEqualTo(range(100_000));
    assertThat(ran).isEqualTo(range(100_000));
  }

  @Test
  @DisplayName("each branch of the List applicative fills a list of its own")
  void eachListBranchHasItsOwnList() {
    // Element 40, in the second run, branches; the first run is shared by both branches
    Kind<ListKind.Witness, List<Integer>> result =
        BalancedTraverse.traverse(
            range(41),
            i -> LIST.widen(i == 40 ? List.of(40, -41) : List.of(i)),
            ListMonad.INSTANCE);

    List<List<Integer>> branches = LIST.narrow(result);
    assertThat(branches).hasSize(2);
    assertThat(branches.get(0)).isNotSameAs(branches.get(1));
    assertThat(branches.get(0)).endsWith(40);
    assertThat(branches.get(1)).endsWith(-41);
    assertThat(branches.get(0).subList(0, 40)).isEqualTo(range(40));
    assertThat(branches.get(1).subList(0, 40)).isEqualTo(range(40));
  }

  @Test
  @DisplayName("each run of an IO fills a list of its own, with that run's results")
  void eachIoRunHasItsOwnList() {
    int[] runs = {0};
    Kind<org.higherkindedj.hkt.io.IOKind.Witness, List<Integer>> result =
        BalancedTraverse.traverse(
            range(100),
            i -> IO_OP.widen(IO.delay(() -> i + 1_000 * runs[0])),
            Instances.monad(io()));

    List<Integer> first = IO_OP.unsafeRunSync(result);
    runs[0]++;
    List<Integer> second = IO_OP.unsafeRunSync(result);

    assertThat(first).isEqualTo(range(100));
    assertThat(second).isEqualTo(range(100).stream().map(i -> i + 1_000).toList());
    // The second run wrote into a new list, not into the first run's
    assertThat(first).isEqualTo(range(100));
  }

  @ParameterizedTest(name = "failing at element {0}")
  @ValueSource(ints = {0, 31, 32, 63, 64, 999})
  @DisplayName("under Either, f runs on no element after the first failure")
  void eitherStopsAtTheFirstFailure(int failing) {
    List<Integer> applied = new ArrayList<>();

    Kind<EitherKind.Witness<String>, List<Integer>> result =
        BalancedTraverse.traverse(
            range(1_000),
            i -> {
              applied.add(i);
              return EITHER.widen(i == failing ? Either.left("e" + i) : Either.right(i));
            },
            Instances.monadError(either()));

    assertThat(EITHER.narrow(result).getLeft()).isEqualTo("e" + failing);
    assertThat(applied).isEqualTo(range(failing + 1));
  }

  @Test
  @DisplayName("a list without random access is read in order, never by index")
  void readsAListWithoutRandomAccessInOrder() {
    List<Integer> linked =
        new LinkedList<>(range(100)) {
          @Override
          public Integer get(int index) {
            throw new AssertionError("get(" + index + ") walks the list from one end");
          }
        };

    Kind<IdKind.Witness, List<Integer>> result =
        BalancedTraverse.traverse(linked, Id::of, IdMonad.instance());

    assertThat(ID.narrow(result).value()).isEqualTo(range(100));
  }

  @Test
  @DisplayName("a null result is kept in its place")
  void keepsANullResult() {
    Kind<IdKind.Witness, List<@Nullable Integer>> result =
        BalancedTraverse.traverse(range(40), i -> Id.of(i == 33 ? null : i), IdMonad.instance());

    List<@Nullable Integer> values = ID.narrow(result).value();
    assertThat(values).hasSize(40);
    assertThat(values.get(33)).isNull();
    assertThat(values.get(34)).isEqualTo(34);
  }
}
