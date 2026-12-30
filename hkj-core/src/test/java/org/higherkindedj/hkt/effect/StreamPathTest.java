// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.effect;

import static org.assertj.core.api.Assertions.*;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;
import org.higherkindedj.hkt.Monoid;
import org.higherkindedj.hkt.Monoids;
import org.higherkindedj.hkt.test.fixtures.CountingListMonoid;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * Comprehensive test suite for StreamPath.
 *
 * <p>Tests cover factory methods, lazy stream operations, Composable/Combinable/Chainable
 * operations, and conversions.
 */
@DisplayName("StreamPath<A> Complete Test Suite")
class StreamPathTest {

  private static final String TEST_VALUE = "test";

  @Nested
  @DisplayName("Factory Methods via Path")
  class FactoryMethodsTests {

    @Test
    @DisplayName("Path.stream() creates StreamPath from Stream")
    void streamFromStreamCreatesPath() {
      StreamPath<Integer> path = Path.stream(Stream.of(1, 2, 3));

      assertThat(path.toList()).containsExactly(1, 2, 3);
    }

    @Test
    @DisplayName("Path.streamFromList() creates StreamPath from List")
    void streamFromListCreatesPath() {
      StreamPath<Integer> path = Path.streamFromList(List.of(1, 2, 3));

      assertThat(path.toList()).containsExactly(1, 2, 3);
    }

    @Test
    @DisplayName("Path.streamPure() creates single-element StreamPath")
    void streamPureCreatesSingleElement() {
      StreamPath<String> path = Path.streamPure(TEST_VALUE);

      assertThat(path.toList()).containsExactly(TEST_VALUE);
    }

    @Test
    @DisplayName("Path.streamEmpty() creates empty StreamPath")
    void streamEmptyCreatesEmpty() {
      StreamPath<String> path = Path.streamEmpty();

      assertThat(path.toList()).isEmpty();
    }

    @Test
    @DisplayName("Path.streamIterate() creates infinite stream")
    void streamIterateCreatesInfinite() {
      StreamPath<Integer> path = Path.streamIterate(1, n -> n + 1).take(5);

      assertThat(path.toList()).containsExactly(1, 2, 3, 4, 5);
    }

    @Test
    @DisplayName("StreamPath.of(Stream) creates path from stream")
    void staticOfFromStream() {
      StreamPath<Integer> path = StreamPath.of(Stream.of(1, 2, 3));

      assertThat(path.toList()).containsExactly(1, 2, 3);
    }

    @Test
    @DisplayName("StreamPath.fromList() creates path from list")
    void staticFromList() {
      StreamPath<Integer> path = StreamPath.fromList(List.of(1, 2, 3));

      assertThat(path.toList()).containsExactly(1, 2, 3);
    }

    @Test
    @DisplayName("StreamPath.pure() creates single element")
    void staticPureCreatesSingle() {
      StreamPath<String> path = StreamPath.pure(TEST_VALUE);

      assertThat(path.toList()).containsExactly(TEST_VALUE);
    }

    @Test
    @DisplayName("StreamPath.empty() creates empty path")
    void staticEmptyCreatesEmpty() {
      StreamPath<String> path = StreamPath.empty();

      assertThat(path.toList()).isEmpty();
    }

    @Test
    @DisplayName("StreamPath.iterate() creates infinite stream")
    void staticIterateCreatesInfinite() {
      StreamPath<Integer> path = StreamPath.iterate(0, n -> n + 2).take(5);

      assertThat(path.toList()).containsExactly(0, 2, 4, 6, 8);
    }

    @Test
    @DisplayName("StreamPath.generate() creates from supplier")
    void staticGenerateCreatesFromSupplier() {
      AtomicInteger counter = new AtomicInteger(0);
      StreamPath<Integer> path = StreamPath.generate(counter::incrementAndGet).take(3);

      assertThat(path.toList()).containsExactly(1, 2, 3);
    }

    @Test
    @DisplayName("StreamPath.fromSupplier() creates from stream supplier")
    void staticFromSupplierCreatesPath() {
      AtomicInteger callCount = new AtomicInteger(0);
      StreamPath<Integer> path =
          StreamPath.fromSupplier(
              () -> {
                callCount.incrementAndGet();
                return Stream.of(1, 2, 3);
              });

      // First call
      assertThat(path.toList()).containsExactly(1, 2, 3);
      assertThat(callCount.get()).isEqualTo(1);

      // Second call should create fresh stream
      assertThat(path.toList()).containsExactly(1, 2, 3);
      assertThat(callCount.get()).isEqualTo(2);
    }
  }

  @Nested
  @DisplayName("Run and Terminal Methods")
  class RunAndTerminalMethodsTests {

    @Test
    @DisplayName("run() returns fresh stream")
    void runReturnsFreshStream() {
      StreamPath<Integer> path = StreamPath.fromList(List.of(1, 2, 3));

      // Can consume run() multiple times
      assertThat(path.run().toList()).containsExactly(1, 2, 3);
      assertThat(path.run().toList()).containsExactly(1, 2, 3);
    }

    @Test
    @DisplayName("toList() collects to list")
    void toListCollectsToList() {
      StreamPath<Integer> path = StreamPath.fromList(List.of(1, 2, 3));

      assertThat(path.toList()).containsExactly(1, 2, 3);
    }

    @Test
    @DisplayName("headOption() returns first element")
    void headOptionReturnsFirst() {
      StreamPath<Integer> path = StreamPath.fromList(List.of(1, 2, 3));

      assertThat(path.headOption()).contains(1);
    }

    @Test
    @DisplayName("headOption() returns empty for empty stream")
    void headOptionReturnsEmptyForEmpty() {
      StreamPath<Integer> path = StreamPath.empty();

      assertThat(path.headOption()).isEmpty();
    }

    @Test
    @DisplayName("count() returns element count")
    void countReturnsElementCount() {
      StreamPath<Integer> path = StreamPath.fromList(List.of(1, 2, 3));

      assertThat(path.count()).isEqualTo(3);
    }
  }

  @Nested
  @DisplayName("Composable Operations (map, peek)")
  class ComposableOperationsTests {

    @Test
    @DisplayName("map() transforms elements lazily")
    void mapTransformsElementsLazily() {
      AtomicInteger evalCount = new AtomicInteger(0);
      StreamPath<Integer> path = StreamPath.fromList(List.of(1, 2, 3));

      StreamPath<Integer> result =
          path.map(
              n -> {
                evalCount.incrementAndGet();
                return n * 2;
              });

      assertThat(evalCount.get()).isZero(); // Lazy
      assertThat(result.toList()).containsExactly(2, 4, 6);
      assertThat(evalCount.get()).isEqualTo(3);
    }

    @Test
    @DisplayName("map() validates null mapper")
    void mapValidatesNullMapper() {
      StreamPath<String> path = StreamPath.pure(TEST_VALUE);

      assertThatNullPointerException()
          .isThrownBy(() -> path.map(null))
          .withMessageContaining("mapper must not be null");
    }

    @Test
    @DisplayName("map() chains correctly")
    void mapChainsCorrectly() {
      StreamPath<String> path = StreamPath.fromList(List.of("hello", "world"));

      StreamPath<String> result = path.map(String::toUpperCase).map(s -> s + "!");

      assertThat(result.toList()).containsExactly("HELLO!", "WORLD!");
    }

    @Test
    @DisplayName("peek() observes elements without modifying")
    void peekObservesElementsWithoutModifying() {
      StreamPath<Integer> path = StreamPath.fromList(List.of(1, 2, 3));
      AtomicInteger sum = new AtomicInteger(0);

      StreamPath<Integer> result = path.peek(sum::addAndGet);

      assertThat(result.toList()).containsExactly(1, 2, 3);
      assertThat(sum.get()).isEqualTo(6);
    }
  }

  @Nested
  @DisplayName("Chainable Operations (via, flatMap, then)")
  class ChainableOperationsTests {

    @Test
    @DisplayName("via() performs flatMap")
    void viaPerformsFlatMap() {
      StreamPath<Integer> path = StreamPath.fromList(List.of(1, 2));

      StreamPath<String> result = path.via(n -> StreamPath.of(n + "a", n + "b"));

      assertThat(result.toList()).containsExactly("1a", "1b", "2a", "2b");
    }

    @Test
    @DisplayName("via() validates null mapper")
    void viaValidatesNullMapper() {
      StreamPath<String> path = StreamPath.pure(TEST_VALUE);

      assertThatNullPointerException()
          .isThrownBy(() -> path.via(null))
          .withMessageContaining("mapper must not be null");
    }

    @Test
    @DisplayName("via() validates non-null result")
    void viaValidatesNonNullResult() {
      StreamPath<String> path = StreamPath.pure(TEST_VALUE);

      assertThatNullPointerException()
          .isThrownBy(() -> path.via(s -> null).toList())
          .withMessageContaining("mapper must not return null");
    }

    @Test
    @DisplayName("via() validates result is StreamPath")
    @SuppressWarnings("path-type-mismatch") // the mismatch is the behaviour under test
    void viaValidatesResultType() {
      StreamPath<String> path = StreamPath.pure(TEST_VALUE);

      assertThatIllegalArgumentException()
          .isThrownBy(() -> path.via(Mismatched.step(s -> Path.just(s))).toList())
          .withMessageContaining(
              "Type mismatch in via(): expected StreamPath but mapper returned MaybePath")
          .withMessageContaining("Use conversion methods");
    }

    @Test
    @DisplayName("then() validates result is StreamPath")
    @SuppressWarnings("path-type-mismatch") // the mismatch is the behaviour under test
    void thenValidatesResultType() {
      StreamPath<String> path = StreamPath.pure(TEST_VALUE);

      assertThatIllegalArgumentException()
          .isThrownBy(() -> path.then(Mismatched.supplier(() -> Path.just(TEST_VALUE))).toList())
          .withMessageContaining(
              "Type mismatch in then(): expected StreamPath but supplier returned MaybePath")
          .withMessageContaining("Use conversion methods");
    }

    @Test
    @DisplayName("then() names the supplier when it returns null")
    void thenRejectsNullSupplierResult() {
      StreamPath<String> path = StreamPath.pure(TEST_VALUE);

      assertThatNullPointerException()
          .isThrownBy(() -> path.then(() -> null).toList())
          .withMessage("supplier must not return null");
    }

    @Test
    @DisplayName("flatMap() is alias for via")
    void flatMapIsAliasForVia() {
      StreamPath<Integer> path = StreamPath.fromList(List.of(1, 2));

      StreamPath<Integer> viaResult = path.via(n -> StreamPath.of(n, n * 10));
      @SuppressWarnings("unchecked")
      StreamPath<Integer> flatMapResult =
          (StreamPath<Integer>) path.flatMap(n -> StreamPath.of(n, n * 10));

      assertThat(flatMapResult.toList()).isEqualTo(viaResult.toList());
    }

    @Test
    @DisplayName("then() replaces each element with supplied stream")
    void thenReplacesElements() {
      StreamPath<String> path = StreamPath.fromList(List.of("a", "b"));

      StreamPath<Integer> result = path.then(() -> StreamPath.of(1, 2));

      assertThat(result.toList()).containsExactly(1, 2, 1, 2);
    }
  }

  @Nested
  @DisplayName("Combinable Operations (zipWith)")
  class CombinableOperationsTests {

    @Test
    @DisplayName("zipWith() pairs elements by position")
    void zipWithPairsElementsByPosition() {
      StreamPath<Integer> first = StreamPath.fromList(List.of(1, 2));
      StreamPath<String> second = StreamPath.fromList(List.of("a", "b"));

      StreamPath<String> result = first.zipWith(second, (n, s) -> n + s);

      assertThat(result.toList()).containsExactly("1a", "2b");
    }

    @Test
    @DisplayName("zipWith() stops at the end of the shorter path")
    void zipWithStopsAtTheEndOfTheShorterPath() {
      StreamPath<Integer> three = StreamPath.fromList(List.of(1, 2, 3));
      StreamPath<String> two = StreamPath.fromList(List.of("a", "b"));

      assertThat(three.zipWith(two, (n, s) -> n + s).toList()).containsExactly("1a", "2b");
      assertThat(two.zipWith(three, (s, n) -> s + n).toList()).containsExactly("a1", "b2");
    }

    @Test
    @DisplayName("zipWith() reads the longer path only as far as the shorter one")
    void zipWithReadsTheLongerPathOnlyAsFarAsTheShorterOne() {
      AtomicInteger reads = new AtomicInteger();
      StreamPath<Integer> numbers =
          StreamPath.fromSupplier(
              () -> Stream.iterate(1, n -> n + 1).limit(1_000).peek(n -> reads.incrementAndGet()));
      StreamPath<String> letters = StreamPath.fromList(List.of("a", "b"));

      StreamPath<String> result = letters.zipWith(numbers, (s, n) -> s + n);

      assertThat(reads).hasValue(0);
      assertThat(result.toList()).containsExactly("a1", "b2");
      assertThat(reads).hasValue(2);
    }

    @Test
    @DisplayName("zipWith() validates null parameters")
    void zipWithValidatesNullParameters() {
      StreamPath<String> path = StreamPath.pure(TEST_VALUE);

      assertThatNullPointerException()
          .isThrownBy(() -> path.zipWith(null, (a, b) -> a + b))
          .withMessageContaining("other must not be null");

      assertThatNullPointerException()
          .isThrownBy(() -> path.zipWith(StreamPath.pure("x"), null))
          .withMessageContaining("combiner must not be null");
    }

    @Test
    @DisplayName("zipWith() throws when given non-StreamPath")
    @SuppressWarnings("path-type-mismatch") // the mismatch is the behaviour under test
    void zipWithThrowsWhenGivenNonStreamPath() {
      StreamPath<String> path = StreamPath.pure(TEST_VALUE);
      IdPath<Integer> idPath = Path.id(42);

      assertThatIllegalArgumentException()
          .isThrownBy(() -> path.zipWith(Mismatched.other(idPath), (s, i) -> s + i))
          .withMessageContaining(
              "Type mismatch in zipWith(): expected StreamPath but other was IdPath")
          .withMessageContaining("Use conversion methods");
    }

    @Test
    @DisplayName("zipWith3() pairs elements by position, as long as the shortest path")
    void zipWith3PairsElementsByPosition() {
      StreamPath<Integer> first = StreamPath.fromList(List.of(1, 2, 3));
      StreamPath<String> second = StreamPath.fromList(List.of("a", "b"));
      StreamPath<String> third = StreamPath.fromList(List.of("x", "y", "z"));

      StreamPath<String> result = first.zipWith3(second, third, (n, s, t) -> n + s + t);

      assertThat(result.toList()).containsExactly("1ax", "2by");
    }

    @Test
    @DisplayName("zipWith3() validates null parameters")
    void zipWith3ValidatesNullParameters() {
      StreamPath<String> path = StreamPath.pure(TEST_VALUE);

      assertThatNullPointerException()
          .isThrownBy(() -> path.zipWith3(null, path, (a, b, c) -> a))
          .withMessageContaining("second must not be null");

      assertThatNullPointerException()
          .isThrownBy(() -> path.zipWith3(path, null, (a, b, c) -> a))
          .withMessageContaining("third must not be null");

      assertThatNullPointerException()
          .isThrownBy(() -> path.zipWith3(path, path, null))
          .withMessageContaining("combiner must not be null");
    }

    @Test
    @DisplayName("zipWith3() reads each path once per run")
    void zipWith3ReadsEachPathOncePerRun() {
      AtomicInteger secondReads = new AtomicInteger();
      AtomicInteger thirdReads = new AtomicInteger();
      StreamPath<Integer> first = StreamPath.fromList(List.of(1, 2));
      StreamPath<Integer> second =
          StreamPath.fromSupplier(
              () -> {
                secondReads.incrementAndGet();
                return Stream.of(10, 20);
              });
      StreamPath<Integer> third =
          StreamPath.fromSupplier(
              () -> {
                thirdReads.incrementAndGet();
                return Stream.of(100, 200);
              });

      StreamPath<Integer> result = first.zipWith3(second, third, (a, b, c) -> a + b + c);

      assertThat(secondReads).hasValue(0);
      assertThat(thirdReads).hasValue(0);
      assertThat(result.toList()).containsExactly(111, 222);
      assertThat(secondReads).hasValue(1);
      assertThat(thirdReads).hasValue(1);
    }
  }

  @Nested
  @DisplayName("Stream-Specific Operations")
  class StreamSpecificOperationsTests {

    @Test
    @DisplayName("filter() keeps matching elements")
    void filterKeepsMatchingElements() {
      StreamPath<Integer> path = StreamPath.fromList(List.of(1, 2, 3, 4, 5));

      StreamPath<Integer> result = path.filter(n -> n % 2 == 0);

      assertThat(result.toList()).containsExactly(2, 4);
    }

    @Test
    @DisplayName("take() limits elements")
    void takeLimitsElements() {
      StreamPath<Integer> path = StreamPath.iterate(1, n -> n + 1);

      StreamPath<Integer> result = path.take(5);

      assertThat(result.toList()).containsExactly(1, 2, 3, 4, 5);
    }

    @Test
    @DisplayName("drop() skips elements")
    void dropSkipsElements() {
      StreamPath<Integer> path = StreamPath.fromList(List.of(1, 2, 3, 4, 5));

      StreamPath<Integer> result = path.drop(2);

      assertThat(result.toList()).containsExactly(3, 4, 5);
    }

    @Test
    @DisplayName("takeWhile() takes while predicate holds")
    void takeWhileTakesWhilePredicateHolds() {
      StreamPath<Integer> path = StreamPath.fromList(List.of(1, 2, 3, 4, 5));

      StreamPath<Integer> result = path.takeWhile(n -> n < 4);

      assertThat(result.toList()).containsExactly(1, 2, 3);
    }

    @Test
    @DisplayName("dropWhile() drops while predicate holds")
    void dropWhileDropsWhilePredicateHolds() {
      StreamPath<Integer> path = StreamPath.fromList(List.of(1, 2, 3, 4, 5));

      StreamPath<Integer> result = path.dropWhile(n -> n < 3);

      assertThat(result.toList()).containsExactly(3, 4, 5);
    }

    @Test
    @DisplayName("distinct() removes duplicates")
    void distinctRemovesDuplicates() {
      StreamPath<Integer> path = StreamPath.fromList(List.of(1, 2, 2, 3, 1, 4));

      StreamPath<Integer> result = path.distinct();

      assertThat(result.toList()).containsExactly(1, 2, 3, 4);
    }

    @Test
    @DisplayName("sorted() sorts elements")
    void sortedSortsElements() {
      StreamPath<Integer> path = StreamPath.fromList(List.of(3, 1, 4, 1, 5));

      StreamPath<Integer> result = path.sorted();

      assertThat(result.toList()).containsExactly(1, 1, 3, 4, 5);
    }

    @Test
    @DisplayName("sorted(comparator) sorts with custom comparator")
    void sortedWithComparatorSorts() {
      StreamPath<String> path = StreamPath.fromList(List.of("apple", "pie", "banana"));

      StreamPath<String> result = path.sorted((a, b) -> Integer.compare(a.length(), b.length()));

      assertThat(result.toList()).containsExactly("pie", "apple", "banana");
    }

    @Test
    @DisplayName("concat() combines two streams")
    void concatCombinesStreams() {
      StreamPath<Integer> first = StreamPath.fromList(List.of(1, 2));
      StreamPath<Integer> second = StreamPath.fromList(List.of(3, 4));

      StreamPath<Integer> result = first.concat(second);

      assertThat(result.toList()).containsExactly(1, 2, 3, 4);
    }

    @Test
    @DisplayName("foldLeft() reduces to single value")
    void foldLeftReducesToSingleValue() {
      StreamPath<Integer> path = StreamPath.fromList(List.of(1, 2, 3, 4));

      Integer result = path.foldLeft(0, Integer::sum);

      assertThat(result).isEqualTo(10);
    }

    @Test
    @DisplayName("foldLeft() throws NullPointerException when f is null")
    void foldLeftThrowsWhenFunctionNull() {
      StreamPath<Integer> path = StreamPath.fromList(List.of(1, 2, 3));

      assertThatThrownBy(() -> path.foldLeft(0, null))
          .isInstanceOf(NullPointerException.class)
          .hasMessageContaining("f must not be null");
    }

    @Test
    @DisplayName("foldRight() folds from right")
    void foldRightFoldsFromRight() {
      StreamPath<String> path = StreamPath.fromList(List.of("a", "b", "c"));

      String result = path.foldRight("", (a, acc) -> a + acc);

      assertThat(result).isEqualTo("abc");
    }

    @Test
    @DisplayName("foldRight() returns initial for an empty stream")
    void foldRightReturnsInitialForEmpty() {
      StreamPath<String> path = StreamPath.empty();

      assertThat(path.foldRight("z", (a, acc) -> a + acc)).isEqualTo("z");
    }

    @Test
    @DisplayName("foldRight() throws NullPointerException when f is null")
    void foldRightThrowsWhenFunctionNull() {
      StreamPath<String> path = StreamPath.fromList(List.of("a"));

      assertThatThrownBy(() -> path.foldRight("", null))
          .isInstanceOf(NullPointerException.class)
          .hasMessageContaining("f must not be null");
    }

    @Test
    @DisplayName("fold() reduces multiple elements with identity")
    void foldReducesMultipleElements() {
      StreamPath<Integer> path = StreamPath.fromList(List.of(1, 2, 3, 4));

      assertThat(path.fold(0, Integer::sum)).isEqualTo(10);
    }

    @Test
    @DisplayName("fold() returns identity for an empty stream")
    void foldReturnsIdentityForEmpty() {
      StreamPath<Integer> path = StreamPath.empty();

      assertThat(path.fold(42, Integer::sum)).isEqualTo(42);
    }

    @Test
    @DisplayName("fold() with a single element combines identity and element")
    void foldSingleElement() {
      StreamPath<Integer> path = StreamPath.pure(7);

      assertThat(path.fold(0, Integer::sum)).isEqualTo(7);
    }

    @Test
    @DisplayName("fold() throws NullPointerException when op is null")
    void foldThrowsWhenOpNull() {
      StreamPath<Integer> path = StreamPath.fromList(List.of(1, 2, 3));

      assertThatThrownBy(() -> path.fold(0, null))
          .isInstanceOf(NullPointerException.class)
          .hasMessageContaining("op must not be null");
    }

    @Test
    @DisplayName("foldMap() maps and combines via a Monoid (type-changing)")
    void foldMapCombinesViaMonoid() {
      StreamPath<Integer> path = StreamPath.fromList(List.of(1, 2, 3));

      String result = path.foldMap(Monoids.string(), i -> i + ",");

      assertThat(result).isEqualTo("1,2,3,");
    }

    @Test
    @DisplayName("foldMap() returns monoid identity for an empty stream")
    void foldMapReturnsEmptyForEmptyStream() {
      StreamPath<Integer> path = StreamPath.empty();

      assertThat(path.foldMap(Monoids.integerAddition(), i -> i)).isEqualTo(0);
    }

    @Test
    @DisplayName("foldMap() combines through combineAll once, and never calls combine")
    void foldMapCombinesThroughCombineAll() {
      CountingListMonoid<Integer> monoid = new CountingListMonoid<>();

      List<Integer> result = StreamPath.fromList(List.of(1, 2, 3)).foldMap(monoid, List::of);

      assertThat(result).containsExactly(1, 2, 3);
      assertThat(monoid.combineAllCalls()).isEqualTo(1);
      assertThat(monoid.combineCalls()).isZero();
    }

    @Test
    @DisplayName(
        "foldMap() hands combineAll a view that runs the stream again each time it is read")
    void foldMapRunsTheStreamForEachRead() {
      AtomicInteger mapped = new AtomicInteger();
      Monoid<Integer> readsTwice =
          new Monoid<>() {
            @Override
            public Integer empty() {
              return 0;
            }

            @Override
            public Integer combine(Integer a, Integer b) {
              return a + b;
            }

            @Override
            public Integer combineAll(Iterable<Integer> elements) {
              int total = 0;
              for (Integer element : elements) {
                total += element;
              }
              for (Integer element : elements) {
                total += element;
              }
              return total;
            }
          };

      Integer result =
          StreamPath.fromList(List.of(1, 2, 3))
              .foldMap(
                  readsTwice,
                  i -> {
                    mapped.incrementAndGet();
                    return i;
                  });

      assertThat(result).isEqualTo(12);
      assertThat(mapped).hasValue(6);
    }

    @Test
    @DisplayName("foldMap() with a single element")
    void foldMapSingleElement() {
      StreamPath<Integer> path = StreamPath.pure(5);

      assertThat(path.foldMap(Monoids.integerAddition(), i -> i * 2)).isEqualTo(10);
    }

    @Test
    @DisplayName("foldMap() throws NullPointerException when monoid is null")
    void foldMapThrowsWhenMonoidNull() {
      StreamPath<Integer> path = StreamPath.pure(1);

      assertThatThrownBy(() -> path.foldMap(null, i -> i))
          .isInstanceOf(NullPointerException.class)
          .hasMessageContaining("monoid must not be null");
    }

    @Test
    @DisplayName("foldMap() throws NullPointerException when f is null")
    void foldMapThrowsWhenFunctionNull() {
      StreamPath<Integer> path = StreamPath.pure(1);

      assertThatThrownBy(() -> path.foldMap(Monoids.integerAddition(), null))
          .isInstanceOf(NullPointerException.class)
          .hasMessageContaining("f must not be null");
    }
  }

  @Nested
  @DisplayName("Conversion Methods")
  class ConversionMethodsTests {

    @Test
    @DisplayName("toNonDetPath() converts to NonDetPath")
    void toNonDetPathConverts() {
      StreamPath<Integer> path = StreamPath.fromList(List.of(1, 2, 3));

      NonDetPath<Integer> result = path.toNonDetPath();

      assertThat(result.run()).containsExactly(1, 2, 3);
    }

    @Test
    @DisplayName("toListPath() converts to ListPath")
    void toListPathConverts() {
      StreamPath<Integer> path = StreamPath.fromList(List.of(1, 2, 3));

      ListPath<Integer> result = path.toListPath();

      assertThat(result.run()).containsExactly(1, 2, 3);

      StreamPath<Integer> emptyPath = StreamPath.fromList(List.of());

      ListPath<Integer> emptyResult = emptyPath.toListPath();

      assertThat(emptyResult.run()).isEmpty();

      // Verifies the conversion's point: ListPath's zipWith pairs by position rather than combining
      // every pair as StreamPath does.
      ListPath<String> letters = StreamPath.fromList(List.of("a", "b", "c")).toListPath();

      ListPath<String> numbers = StreamPath.fromList(List.of("1", "2", "3")).toListPath();

      ListPath<String> zipped = letters.zipWith(numbers, (l, n) -> l + n);

      assertThat(zipped.run()).containsExactly("a1", "b2", "c3");
    }

    @Test
    @DisplayName("toMaybePath() returns Just for first element")
    void toMaybePathReturnsJustForFirst() {
      StreamPath<Integer> path = StreamPath.fromList(List.of(1, 2, 3));

      MaybePath<Integer> result = path.toMaybePath();

      assertThat(result.run().isJust()).isTrue();
      assertThat(result.run().get()).isEqualTo(1);
    }

    @Test
    @DisplayName("toMaybePath() returns Nothing for empty")
    void toMaybePathReturnsNothingForEmpty() {
      StreamPath<Integer> path = StreamPath.empty();

      MaybePath<Integer> result = path.toMaybePath();

      assertThat(result.run().isNothing()).isTrue();
    }

    @Test
    @DisplayName("toIOPath() returns IOPath producing list")
    void toIOPathProducesList() {
      StreamPath<Integer> path = StreamPath.fromList(List.of(1, 2, 3));

      IOPath<List<Integer>> result = path.toIOPath();

      assertThat(result.unsafeRun()).containsExactly(1, 2, 3);
    }
  }

  @Nested
  @DisplayName("Object Methods")
  class ObjectMethodsTests {

    @Test
    @DisplayName("toString() provides meaningful representation")
    void toStringProvidesMeaningfulRepresentation() {
      StreamPath<Integer> path = StreamPath.fromList(List.of(1, 2, 3));

      assertThat(path.toString()).contains("StreamPath");
    }
  }

  @Nested
  @DisplayName("Practical Usage Patterns")
  class PracticalUsagePatternsTests {

    @Test
    @DisplayName("Can process infinite stream with limit")
    void canProcessInfiniteStreamWithLimit() {
      StreamPath<Integer> squares = StreamPath.iterate(1, n -> n + 1).map(n -> n * n).take(5);

      assertThat(squares.toList()).containsExactly(1, 4, 9, 16, 25);
    }

    @Test
    @DisplayName("Can compose stream transformations")
    void canComposeStreamTransformations() {
      StreamPath<String> result =
          StreamPath.fromList(List.of("hello", "world", "foo", "bar"))
              .filter(s -> s.length() > 3)
              .map(String::toUpperCase)
              .sorted();

      assertThat(result.toList()).containsExactly("HELLO", "WORLD");
    }
  }
}
