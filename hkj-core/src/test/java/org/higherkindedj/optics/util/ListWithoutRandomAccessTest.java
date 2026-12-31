// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.optics.util;

import static org.assertj.core.api.Assertions.assertThatCode;

import java.util.LinkedList;
import java.util.List;
import java.util.function.Supplier;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Named;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

@DisplayName("List Optics Without Random Access Tests")
class ListWithoutRandomAccessTest {

  /** A {@code LinkedList} that refuses to be read by index. */
  static final class NoIndexReads<A> extends LinkedList<A> {

    private NoIndexReads(Iterable<A> elements) {
      elements.forEach(this::add);
    }

    static <A> NoIndexReads<A> of(Iterable<A> elements) {
      return new NoIndexReads<>(elements);
    }

    static NoIndexReads<Integer> hundred() {
      return of(IntStream.range(0, 100).boxed().toList());
    }

    @Override
    public A get(int index) {
      throw new AssertionError("read by index at " + index);
    }
  }

  static Stream<Named<Supplier<?>>> operations() {
    return Stream.of(
        Named.of(
            "IndexedTraversals.forList",
            () ->
                IndexedTraversals.imodify(
                    IndexedTraversals.forList(), (index, value) -> value + index, hundred())),
        Named.of(
            "ListTraversals.takingWhile",
            () ->
                Traversals.modify(
                    ListTraversals.takingWhile(value -> value < 50),
                    value -> value * 2,
                    hundred())),
        Named.of(
            "ListTraversals.droppingWhile",
            () ->
                Traversals.modify(
                    ListTraversals.droppingWhile(value -> value < 50),
                    value -> value * 2,
                    hundred())),
        Named.of("ListPrisms.foldRight", () -> ListPrisms.foldRight(hundred(), 0, Integer::sum)),
        Named.of(
            "ListPrisms.mapTrampoline",
            () -> ListPrisms.mapTrampoline(hundred(), value -> value * 2)),
        Named.of(
            "ListPrisms.filterTrampoline",
            () -> ListPrisms.filterTrampoline(hundred(), value -> value % 2 == 0)),
        Named.of("ListPrisms.reverseTrampoline", () -> ListPrisms.reverseTrampoline(hundred())),
        Named.of(
            "ListPrisms.flatMapTrampoline",
            () -> ListPrisms.flatMapTrampoline(hundred(), value -> List.of(value))),
        Named.of(
            "ListPrisms.zipWithTrampoline",
            () -> ListPrisms.zipWithTrampoline(hundred(), hundred(), Integer::sum)),
        Named.of("ListPrisms.takeTrampoline", () -> ListPrisms.takeTrampoline(hundred(), 50)),
        Named.of("ListPrisms.dropTrampoline", () -> ListPrisms.dropTrampoline(hundred(), 50)),
        Named.of("ListPrisms.cons", () -> ListPrisms.<Integer>cons().getOptional(hundred())));
  }

  private static NoIndexReads<Integer> hundred() {
    return NoIndexReads.hundred();
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("operations")
  @DisplayName("should not read a list without random access by index")
  void shouldNotReadByIndex(Supplier<?> operation) {
    assertThatCode(operation::get).doesNotThrowAnyException();
  }
}
