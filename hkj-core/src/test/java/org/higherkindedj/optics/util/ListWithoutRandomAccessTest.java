// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.optics.util;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.LinkedList;
import java.util.List;
import java.util.function.Function;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/** Checks that no operation reads a list by index when each read walks the list from one end. */
@DisplayName("A list without random access")
class ListWithoutRandomAccessTest {

  private static final List<Integer> NUMBERS = IntStream.range(0, 100).boxed().toList();

  static Stream<Arguments> operations() {
    return Stream.of(
        operation(
            "IndexedTraversals.forList",
            list ->
                IndexedTraversals.imodify(
                    IndexedTraversals.<Integer>forList(), (index, n) -> index + n, list)),
        operation("IndexedTraversals.foldList", IndexedTraversals.<Integer>foldList()::getAll),
        operation(
            "ListTraversals.takingWhile",
            list -> Traversals.getAll(ListTraversals.<Integer>takingWhile(n -> n < 50), list)),
        operation(
            "ListTraversals.droppingWhile",
            list -> Traversals.getAll(ListTraversals.<Integer>droppingWhile(n -> n < 50), list)),
        operation(
            "ListPrisms.foldRight", list -> ListPrisms.foldRight(list, "", (n, acc) -> acc + n)),
        operation("ListPrisms.mapTrampoline", list -> ListPrisms.mapTrampoline(list, n -> n + 1)),
        operation(
            "ListPrisms.filterTrampoline",
            list -> ListPrisms.filterTrampoline(list, n -> n % 2 == 0)),
        operation("ListPrisms.reverseTrampoline", ListPrisms::reverseTrampoline),
        operation(
            "ListPrisms.flatMapTrampoline",
            list -> ListPrisms.flatMapTrampoline(list, n -> List.of(n, n))),
        operation(
            "ListPrisms.zipWithTrampoline",
            list -> ListPrisms.zipWithTrampoline(list, list, Integer::sum)),
        operation("ListPrisms.takeTrampoline", list -> ListPrisms.takeTrampoline(list, 50)),
        operation("ListPrisms.dropTrampoline", list -> ListPrisms.dropTrampoline(list, 50)),
        operation(
            "Traversals.partsOf",
            list -> Traversals.partsOf(Traversals.<Integer>forList()).set(list, NUMBERS)));
  }

  static Arguments operation(String name, Function<List<Integer>, Object> operation) {
    return Arguments.of(name, operation);
  }

  @ParameterizedTest(name = "{0} never reads it by index")
  @MethodSource("operations")
  void isNeverReadByIndex(String name, Function<List<Integer>, Object> operation) {
    List<Integer> linked =
        new LinkedList<>(NUMBERS) {
          @Override
          public Integer get(int index) {
            throw new AssertionError("get(" + index + ") walks the list from one end");
          }
        };

    assertThat(operation.apply(linked)).isEqualTo(operation.apply(NUMBERS));
  }
}
