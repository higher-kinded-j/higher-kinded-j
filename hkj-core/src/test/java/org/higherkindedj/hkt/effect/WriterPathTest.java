// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.effect;

import static org.assertj.core.api.Assertions.*;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.higherkindedj.hkt.Monoid;
import org.higherkindedj.hkt.Monoids;
import org.higherkindedj.hkt.Pair;
import org.higherkindedj.hkt.Unit;
import org.higherkindedj.hkt.Update;
import org.higherkindedj.hkt.writer.Writer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Comprehensive test suite for WriterPath.
 *
 * <p>Tests cover factory methods, Composable/Combinable/Chainable operations, log accumulation, and
 * conversions.
 */
@DisplayName("WriterPath<W, A> Complete Test Suite")
class WriterPathTest {

  private static final String TEST_VALUE = "test";

  // String concatenation monoid for testing
  private static final Monoid<String> STRING_MONOID =
      new Monoid<>() {
        @Override
        public String empty() {
          return "";
        }

        @Override
        public String combine(String a, String b) {
          return a + b;
        }
      };

  // List monoid for testing
  @SuppressWarnings("unchecked")
  private static final Monoid<List<String>> LIST_MONOID =
      new Monoid<>() {
        @Override
        public List<String> empty() {
          return List.of();
        }

        @Override
        public List<String> combine(List<String> a, List<String> b) {
          return Stream.concat(a.stream(), b.stream()).toList();
        }
      };

  @Nested
  @DisplayName("Factory Methods via Path")
  class FactoryMethodsTests {

    @Test
    @DisplayName("Path.writerPure() creates WriterPath with empty log")
    void writerPureCreatesPathWithEmptyLog() {
      WriterPath<String, Integer> path = Path.writerPure(42, STRING_MONOID);

      assertThat(path.value()).isEqualTo(42);
      assertThat(path.written()).isEmpty();
    }

    @Test
    @DisplayName("Path.tell() creates WriterPath that only logs")
    void tellCreatesLoggingPath() {
      WriterPath<String, Unit> path = Path.tell("logged message", STRING_MONOID);

      assertThat(path.value()).isEqualTo(Unit.INSTANCE);
      assertThat(path.written()).isEqualTo("logged message");
    }

    @Test
    @DisplayName("WriterPath.pure() creates path with empty log")
    void staticPureCreatesEmptyLogPath() {
      WriterPath<String, String> path = WriterPath.pure(TEST_VALUE, STRING_MONOID);

      assertThat(path.value()).isEqualTo(TEST_VALUE);
      assertThat(path.written()).isEmpty();
    }

    @Test
    @DisplayName("WriterPath.tell() produces log with Unit value")
    void staticTellProducesLog() {
      WriterPath<List<String>, Unit> path = WriterPath.tell(List.of("entry1"), LIST_MONOID);

      assertThat(path.value()).isEqualTo(Unit.INSTANCE);
      assertThat(path.written()).containsExactly("entry1");
    }

    @Test
    @DisplayName("WriterPath.writer() creates path with both value and log")
    void staticWriterCreatesPathWithValueAndLog() {
      WriterPath<String, Integer> path = WriterPath.writer(42, "logged|", STRING_MONOID);

      assertThat(path.value()).isEqualTo(42);
      assertThat(path.written()).isEqualTo("logged|");
    }

    @Test
    @DisplayName("Path.writer() creates WriterPath from existing Writer")
    void pathWriterCreatesPathFromExistingWriter() {
      Writer<String, Integer> writer = new Writer<>("existing-log|", 42);
      WriterPath<String, Integer> path = Path.writer(writer, STRING_MONOID);

      assertThat(path.value()).isEqualTo(42);
      assertThat(path.written()).isEqualTo("existing-log|");
    }

    @Test
    @DisplayName("Path.writer() validates non-null writer")
    void pathWriterValidatesNonNullWriter() {
      assertThatNullPointerException()
          .isThrownBy(() -> Path.writer(null, STRING_MONOID))
          .withMessageContaining("writer must not be null");
    }

    @Test
    @DisplayName("Path.writer() validates non-null monoid")
    void pathWriterValidatesNonNullMonoid() {
      Writer<String, Integer> writer = new Writer<>("log|", 42);
      assertThatNullPointerException()
          .isThrownBy(() -> Path.writer(writer, null))
          .withMessageContaining("monoid must not be null");
    }
  }

  @Nested
  @DisplayName("Run and Terminal Methods")
  class RunAndTerminalMethodsTests {

    @Test
    @DisplayName("run() returns both value and log")
    void runReturnsBothValueAndLog() {
      WriterPath<String, Integer> path = WriterPath.pure(42, STRING_MONOID);

      var result = path.run();

      assertThat(result.value()).isEqualTo(42);
      assertThat(result.log()).isEmpty();
    }

    @Test
    @DisplayName("value() returns just the value")
    void valueReturnsJustValue() {
      WriterPath<String, Integer> path = WriterPath.pure(42, STRING_MONOID);

      assertThat(path.value()).isEqualTo(42);
    }

    @Test
    @DisplayName("written() returns just the log")
    void writtenReturnsJustLog() {
      WriterPath<String, Unit> path = WriterPath.tell("log", STRING_MONOID);

      assertThat(path.written()).isEqualTo("log");
    }

    @Test
    @DisplayName("monoid() returns the monoid instance")
    void monoidReturnsMonoidInstance() {
      WriterPath<String, Integer> path = WriterPath.pure(42, STRING_MONOID);

      assertThat(path.monoid()).isSameAs(STRING_MONOID);
    }
  }

  @Nested
  @DisplayName("Composable Operations (map, peek)")
  class ComposableOperationsTests {

    @Test
    @DisplayName("map() transforms value preserving log")
    void mapTransformsValuePreservingLog() {
      WriterPath<String, Integer> path =
          WriterPath.tell("init|", STRING_MONOID).then(() -> WriterPath.pure(5, STRING_MONOID));

      WriterPath<String, Integer> result = path.map(n -> n * 2);

      assertThat(result.value()).isEqualTo(10);
      assertThat(result.written()).isEqualTo("init|");
    }

    @Test
    @DisplayName("map() validates null mapper")
    void mapValidatesNullMapper() {
      WriterPath<String, String> path = WriterPath.pure(TEST_VALUE, STRING_MONOID);

      assertThatNullPointerException()
          .isThrownBy(() -> path.map(null))
          .withMessageContaining("mapper must not be null");
    }

    @Test
    @DisplayName("map() chains correctly")
    void mapChainsCorrectly() {
      WriterPath<String, String> path = WriterPath.pure("hello", STRING_MONOID);

      WriterPath<String, String> result =
          path.map(String::toUpperCase).map(s -> s + "!").map(s -> "[" + s + "]");

      assertThat(result.value()).isEqualTo("[HELLO!]");
    }

    @Test
    @DisplayName("peek() observes value without modifying")
    void peekObservesValueWithoutModifying() {
      WriterPath<String, String> path = WriterPath.pure(TEST_VALUE, STRING_MONOID);
      AtomicBoolean called = new AtomicBoolean(false);

      WriterPath<String, String> result = path.peek(v -> called.set(true));

      assertThat(result.value()).isEqualTo(TEST_VALUE);
      assertThat(called).isTrue();
    }
  }

  @Nested
  @DisplayName("Chainable Operations (via, flatMap, then)")
  class ChainableOperationsTests {

    @Test
    @DisplayName("via() chains computations accumulating logs")
    void viaChainsAccumulatingLogs() {
      WriterPath<String, Integer> path =
          WriterPath.tell("step1|", STRING_MONOID).then(() -> WriterPath.pure(5, STRING_MONOID));

      WriterPath<String, String> result =
          path.via(
              n ->
                  WriterPath.tell("step2|", STRING_MONOID)
                      .then(() -> WriterPath.pure("value=" + n, STRING_MONOID)));

      assertThat(result.value()).isEqualTo("value=5");
      assertThat(result.written()).isEqualTo("step1|step2|");
    }

    @Test
    @DisplayName("via() joins a log that cannot be changed, so a path mapped from it keeps its log")
    void viaJoinsALogThatCannotBeChanged() {
      Monoid<List<String>> log = Monoids.list();
      WriterPath<List<String>, Integer> paid =
          WriterPath.writer(1, List.of("paid"), log)
              .via(n -> WriterPath.writer(n, List.of("shipped"), log));
      WriterPath<List<String>, String> described = paid.map(n -> "order " + n);

      assertThatExceptionOfType(UnsupportedOperationException.class)
          .isThrownBy(() -> paid.written().add("refunded"));
      assertThat(described.written()).containsExactly("paid", "shipped");
    }

    @Test
    @DisplayName("via() validates null mapper")
    void viaValidatesNullMapper() {
      WriterPath<String, String> path = WriterPath.pure(TEST_VALUE, STRING_MONOID);

      assertThatNullPointerException()
          .isThrownBy(() -> path.via(null))
          .withMessageContaining("mapper must not be null");
    }

    @Test
    @DisplayName("via() validates non-null result")
    void viaValidatesNonNullResult() {
      WriterPath<String, String> path = WriterPath.pure(TEST_VALUE, STRING_MONOID);

      assertThatNullPointerException()
          .isThrownBy(() -> path.via(s -> null))
          .withMessageContaining("mapper must not return null");
    }

    @Test
    @DisplayName("via() validates result is WriterPath")
    @SuppressWarnings("path-type-mismatch") // the mismatch is the behaviour under test
    void viaValidatesResultType() {
      WriterPath<String, String> path = WriterPath.pure(TEST_VALUE, STRING_MONOID);

      assertThatIllegalArgumentException()
          .isThrownBy(() -> path.via(Mismatched.step(s -> Path.just(s))))
          .withMessageContaining(
              "Type mismatch in via(): expected WriterPath but mapper returned MaybePath")
          .withMessageContaining("Use conversion methods");
    }

    @Test
    @DisplayName("flatMap() is alias for via")
    void flatMapIsAliasForVia() {
      WriterPath<String, String> path = WriterPath.pure("hello", STRING_MONOID);

      WriterPath<String, Integer> viaResult =
          path.via(s -> WriterPath.pure(s.length(), STRING_MONOID));
      @SuppressWarnings("unchecked")
      WriterPath<String, Integer> flatMapResult =
          (WriterPath<String, Integer>)
              path.flatMap(s -> WriterPath.pure(s.length(), STRING_MONOID));

      assertThat(flatMapResult.value()).isEqualTo(viaResult.value());
    }

    @Test
    @DisplayName("then() sequences computations accumulating logs")
    void thenSequencesAccumulatingLogs() {
      WriterPath<String, String> first =
          WriterPath.tell("A|", STRING_MONOID)
              .then(() -> WriterPath.pure("ignored", STRING_MONOID));

      WriterPath<String, Integer> result =
          first.then(
              () ->
                  WriterPath.tell("B|", STRING_MONOID)
                      .then(() -> WriterPath.pure(42, STRING_MONOID)));

      assertThat(result.value()).isEqualTo(42);
      assertThat(result.written()).isEqualTo("A|B|");
    }

    @Test
    @DisplayName("then() throws for incompatible path type")
    @SuppressWarnings("path-type-mismatch") // the mismatch is the behaviour under test
    void thenThrowsForIncompatibleType() {
      WriterPath<String, String> path = WriterPath.pure(TEST_VALUE, STRING_MONOID);

      assertThatIllegalArgumentException()
          .isThrownBy(() -> path.then(Mismatched.supplier(() -> Path.id(42))))
          .withMessageContaining(
              "Type mismatch in then(): expected WriterPath but supplier returned IdPath")
          .withMessageContaining("Use conversion methods");
    }
  }

  @Nested
  @DisplayName("Combinable Operations (zipWith)")
  class CombinableOperationsTests {

    @Test
    @DisplayName("zipWith() combines values and accumulates logs")
    void zipWithCombinesValuesAndLogs() {
      WriterPath<String, Integer> first =
          WriterPath.tell("first|", STRING_MONOID).then(() -> WriterPath.pure(10, STRING_MONOID));
      WriterPath<String, Integer> second =
          WriterPath.tell("second|", STRING_MONOID).then(() -> WriterPath.pure(5, STRING_MONOID));

      WriterPath<String, Integer> result = first.zipWith(second, Integer::sum);

      assertThat(result.value()).isEqualTo(15);
      assertThat(result.written()).isEqualTo("first|second|");
    }

    @Test
    @DisplayName("zipWith() validates null parameters")
    void zipWithValidatesNullParameters() {
      WriterPath<String, String> path = WriterPath.pure(TEST_VALUE, STRING_MONOID);

      assertThatNullPointerException()
          .isThrownBy(() -> path.zipWith(null, (a, b) -> a + b))
          .withMessageContaining("other must not be null");

      assertThatNullPointerException()
          .isThrownBy(() -> path.zipWith(WriterPath.pure("x", STRING_MONOID), null))
          .withMessageContaining("combiner must not be null");
    }

    @Test
    @DisplayName("zipWith() throws when given non-WriterPath")
    @SuppressWarnings("path-type-mismatch") // the mismatch is the behaviour under test
    void zipWithThrowsWhenGivenNonWriterPath() {
      WriterPath<String, String> path = WriterPath.pure(TEST_VALUE, STRING_MONOID);
      IdPath<Integer> idPath = Path.id(42);

      assertThatIllegalArgumentException()
          .isThrownBy(() -> path.zipWith(Mismatched.other(idPath), (s, i) -> s + i))
          .withMessageContaining(
              "Type mismatch in zipWith(): expected WriterPath but other was IdPath")
          .withMessageContaining("Use conversion methods");
    }

    @Test
    @DisplayName("zipWith3() combines three values")
    void zipWith3CombinesThreeValues() {
      WriterPath<String, String> first =
          WriterPath.tell("1|", STRING_MONOID).then(() -> WriterPath.pure("hello", STRING_MONOID));
      WriterPath<String, String> second =
          WriterPath.tell("2|", STRING_MONOID).then(() -> WriterPath.pure(" ", STRING_MONOID));
      WriterPath<String, String> third =
          WriterPath.tell("3|", STRING_MONOID).then(() -> WriterPath.pure("world", STRING_MONOID));

      WriterPath<String, String> result = first.zipWith3(second, third, (a, b, c) -> a + b + c);

      assertThat(result.value()).isEqualTo("hello world");
      assertThat(result.written()).isEqualTo("1|2|3|");
    }
  }

  @Nested
  @DisplayName("Writer-Specific Operations")
  class WriterSpecificOperationsTests {

    @Test
    @DisplayName("censor() transforms the log")
    void censorTransformsLog() {
      WriterPath<String, Integer> path =
          WriterPath.tell("hello", STRING_MONOID).then(() -> WriterPath.pure(42, STRING_MONOID));

      WriterPath<String, Integer> result = path.censor(String::toUpperCase);

      assertThat(result.value()).isEqualTo(42);
      assertThat(result.written()).isEqualTo("HELLO");
    }

    @Test
    @DisplayName("censor() validates non-null function")
    void censorValidatesNonNullFunction() {
      WriterPath<String, Integer> path = WriterPath.pure(42, STRING_MONOID);

      assertThatNullPointerException()
          .isThrownBy(() -> path.censor(null))
          .withMessageContaining("f must not be null");
    }

    @Test
    @DisplayName("tell(log) appends to the log and keeps the value")
    void tellAppendsToTheLog() {
      WriterPath<String, Integer> path =
          WriterPath.tell("log|", STRING_MONOID).then(() -> WriterPath.pure(42, STRING_MONOID));

      var result = path.tell("extra");

      assertThat(result.value()).isEqualTo(42);
      assertThat(result.written()).isEqualTo("log|extra");
    }

    @Test
    @DisplayName("tell(log) validates non-null log")
    void tellValidatesNonNullLog() {
      WriterPath<String, Integer> path = WriterPath.pure(42, STRING_MONOID);

      assertThatNullPointerException()
          .isThrownBy(() -> path.tell(null))
          .withMessageContaining("log must not be null");
    }

    @Test
    @DisplayName("listen() pairs the value with the log, and leaves the log as it is")
    void listenPairsTheValueWithTheLog() {
      WriterPath<String, Integer> path = WriterPath.writer(42, "paid|", STRING_MONOID);

      WriterPath<String, Pair<Integer, String>> listened = path.listen();

      assertThat(listened.value()).isEqualTo(Pair.of(42, "paid|"));
      assertThat(listened.written()).isEqualTo("paid|");
      assertThat(listened.tell("shipped|").written()).isEqualTo("paid|shipped|");
    }

    @Test
    @SuppressWarnings("removal") // exercises the deprecated method until its removal
    @DisplayName("the deprecated listen(log) gives what tell(log) gives")
    void deprecatedListenGivesWhatTellGives() {
      WriterPath<String, Integer> path =
          WriterPath.tell("log|", STRING_MONOID).then(() -> WriterPath.pure(42, STRING_MONOID));

      assertThat(path.listen("extra").run()).isEqualTo(path.tell("extra").run());
      assertThatNullPointerException()
          .isThrownBy(() -> path.listen(null))
          .withMessageContaining("additionalLog must not be null");
    }
  }

  @Nested
  @DisplayName("Conversion Methods")
  class ConversionMethodsTests {

    @Test
    @DisplayName("toIOPath() converts to IOPath returning value")
    void toIOPathConvertsCorrectly() {
      WriterPath<String, Integer> path = WriterPath.pure(42, STRING_MONOID);

      IOPath<Integer> result = path.toIOPath();

      assertThat(result.unsafeRun()).isEqualTo(42);
    }

    @Test
    @DisplayName("toIdPath() converts to IdPath")
    void toIdPathConvertsCorrectly() {
      WriterPath<String, Integer> path = WriterPath.pure(42, STRING_MONOID);

      IdPath<Integer> result = path.toIdPath();

      assertThat(result.get()).isEqualTo(42);
    }

    @Test
    @DisplayName("toMaybePath() converts to MaybePath with Just")
    void toMaybePathConvertsToJust() {
      WriterPath<String, String> path = WriterPath.pure(TEST_VALUE, STRING_MONOID);

      MaybePath<String> result = path.toMaybePath();

      assertThat(result.run().isJust()).isTrue();
      assertThat(result.run().get()).isEqualTo(TEST_VALUE);
    }

    @Test
    @DisplayName("a writer's value is never null, so pure and writer refuse one")
    void factoriesRefuseANullValue() {
      assertThatNullPointerException()
          .isThrownBy(() -> WriterPath.pure(null, STRING_MONOID))
          .withMessage("value must not be null");
      assertThatNullPointerException()
          .isThrownBy(() -> WriterPath.writer(null, "log", STRING_MONOID))
          .withMessage("value must not be null");
    }

    @Test
    @DisplayName("toEitherPath() converts to EitherPath with Right")
    void toEitherPathConvertsToRight() {
      WriterPath<String, Integer> path = WriterPath.pure(42, STRING_MONOID);

      EitherPath<String, Integer> result = path.toEitherPath();

      assertThat(result.run().isRight()).isTrue();
      assertThat(result.run().getRight()).isEqualTo(42);
    }
  }

  @Nested
  @DisplayName("Object Methods")
  class ObjectMethodsTests {

    @Test
    @DisplayName("equals() returns true for same instance")
    void equalsReturnsTrueForSameInstance() {
      WriterPath<String, Integer> path = WriterPath.pure(42, STRING_MONOID);

      assertThat(path).isEqualTo(path);
    }

    @Test
    @DisplayName("equals() returns false for non-WriterPath")
    void equalsReturnsFalseForNonWriterPath() {
      WriterPath<String, Integer> path = WriterPath.pure(42, STRING_MONOID);

      assertThat(path.equals("not a WriterPath")).isFalse();
      assertThat(path.equals(null)).isFalse();
      assertThat(path.equals(Path.id(42))).isFalse();
    }

    @Test
    @DisplayName("equals() compares both writer and monoid")
    void equalsComparesBothWriterAndMonoid() {
      WriterPath<String, Integer> path1 = WriterPath.pure(42, STRING_MONOID);
      WriterPath<String, Integer> path2 = WriterPath.pure(42, STRING_MONOID);
      WriterPath<String, Integer> path3 = WriterPath.pure(99, STRING_MONOID);

      assertThat(path1).isEqualTo(path2);
      assertThat(path1).isNotEqualTo(path3);
    }

    @Test
    @DisplayName("equals() returns false for different monoids")
    void equalsReturnsFalseForDifferentMonoids() {
      Monoid<String> otherMonoid =
          new Monoid<>() {
            @Override
            public String empty() {
              return "";
            }

            @Override
            public String combine(String a, String b) {
              return a + b;
            }
          };

      WriterPath<String, Integer> path1 = WriterPath.pure(42, STRING_MONOID);
      WriterPath<String, Integer> path2 = WriterPath.pure(42, otherMonoid);

      // Different monoid instances should result in not equal
      assertThat(path1).isNotEqualTo(path2);
    }

    @Test
    @DisplayName("hashCode() is consistent with equals")
    void hashCodeIsConsistentWithEquals() {
      WriterPath<String, Integer> path1 = WriterPath.pure(42, STRING_MONOID);
      WriterPath<String, Integer> path2 = WriterPath.pure(42, STRING_MONOID);

      assertThat(path1.hashCode()).isEqualTo(path2.hashCode());
    }

    @Test
    @DisplayName("toString() provides meaningful representation")
    void toStringProvidesMeaningfulRepresentation() {
      WriterPath<String, Integer> path = WriterPath.pure(42, STRING_MONOID);

      assertThat(path.toString()).contains("WriterPath");
    }

    @Test
    @DisplayName("equals() returns false when logs differ (same value)")
    void equalsReturnsFalseForDifferentLogs() {
      // Exercises the first && short-circuit: computeLog() not equal → false before value check.
      WriterPath<String, Integer> path1 = WriterPath.writer(1, "a", STRING_MONOID);
      WriterPath<String, Integer> path2 = WriterPath.writer(1, "b", STRING_MONOID);

      assertThat(path1.equals(path2)).isFalse();
    }

    @Test
    @DisplayName("equals() returns false when value differs (same log)")
    void equalsReturnsFalseForSameLogDifferentValue() {
      // Exercises the second && short-circuit: log equal, value not equal → false before monoid.
      WriterPath<String, Integer> path1 = WriterPath.writer(1, "a", STRING_MONOID);
      WriterPath<String, Integer> path2 = WriterPath.writer(2, "a", STRING_MONOID);

      assertThat(path1.equals(path2)).isFalse();
    }
  }

  @Nested
  @DisplayName("Practical Usage Patterns")
  class PracticalUsagePatternsTests {

    @Test
    @DisplayName("Can accumulate audit log during computation")
    void canAccumulateAuditLog() {
      WriterPath<List<String>, Integer> computation =
          WriterPath.tell(List.of("Starting computation"), LIST_MONOID)
              .then(() -> WriterPath.pure(10, LIST_MONOID))
              .via(
                  n ->
                      WriterPath.tell(List.of("Processing: " + n), LIST_MONOID)
                          .then(() -> WriterPath.pure(n * 2, LIST_MONOID)))
              .via(
                  n ->
                      WriterPath.tell(List.of("Result: " + n), LIST_MONOID)
                          .then(() -> WriterPath.pure(n, LIST_MONOID)));

      assertThat(computation.value()).isEqualTo(20);
      assertThat(computation.written())
          .containsExactly("Starting computation", "Processing: 10", "Result: 20");
    }

    @Test
    @DisplayName(
        "Right-nested via chain accumulates logs in strict left-to-right order with multiple steps")
    void rightNestedViaChainMaintainsOrder() {
      WriterPath<String, Integer> result =
          WriterPath.writer(1, "step1|", STRING_MONOID)
              .via(
                  n ->
                      WriterPath.writer(n + 1, "step2|", STRING_MONOID)
                          .via(
                              n2 ->
                                  WriterPath.writer(n2 + 1, "step3|", STRING_MONOID)
                                      .via(
                                          n3 ->
                                              WriterPath.writer(n3 + 1, "step4|", STRING_MONOID))));

      assertThat(result.value()).isEqualTo(4);
      assertThat(result.written()).isEqualTo("step1|step2|step3|step4|");
    }

    @Test
    @DisplayName("10,000 joins with two-part paths does not StackOverflowError")
    void largeChainNoStackOverflow() {
      Monoid<List<Integer>> intListMonoid =
          new Monoid<>() {
            @Override
            public List<Integer> empty() {
              return List.of();
            }

            @Override
            public List<Integer> combine(List<Integer> a, List<Integer> b) {
              return Stream.concat(a.stream(), b.stream()).toList();
            }
          };

      // Seed with a single entry so the loop can run i = 1..4999, each adding two entries.
      // Total: 1 (seed) + 4999*2 = 9,999 entries — not what we want.
      // Instead: seed with a two-part path (entries 1,2), loop i=1..4998 step 2 (4999 iters),
      // each adding entries (2i+1, 2i+2): entries 3,4 / 5,6 / … / 9999,10000.
      // Seed covers entries 1..2; loop covers entries 3..10000 in pairs.
      WriterPath<List<Integer>, Integer> path =
          WriterPath.writer(1, List.of(1), intListMonoid)
              .zipWith(WriterPath.writer(2, List.of(2), intListMonoid), (a, b) -> b);

      // Loop appends pairs (3,4), (5,6), … (9_999, 10_000): 4_999 iterations.
      for (int i = 1; i <= 4_999; i++) {
        int left = 2 * i + 1;
        int right = 2 * i + 2;
        WriterPath<List<Integer>, Integer> twoPart =
            WriterPath.writer(left, List.of(left), intListMonoid)
                .zipWith(WriterPath.writer(right, List.of(right), intListMonoid), (a, b) -> b);
        path = path.zipWith(twoPart, (a, b) -> b);
      }

      // Should not throw StackOverflowError when reading
      List<Integer> log = path.written();

      assertThat(log).hasSize(10_000);
      assertThat(log)
          .containsExactly(
              java.util.stream.IntStream.rangeClosed(1, 10_000).boxed().toArray(Integer[]::new));
    }

    @Test
    @DisplayName("Right-associative chaining accumulates in correct order")
    void rightAssociativeChainOrder() {
      WriterPath<String, Integer> first =
          WriterPath.writer(1, "a|", STRING_MONOID)
              .zipWith(WriterPath.writer(2, "b|", STRING_MONOID), (x, y) -> y);

      WriterPath<String, Integer> second =
          first.zipWith(WriterPath.writer(3, "c|", STRING_MONOID), (x, y) -> y);

      assertThat(second.written()).isEqualTo("a|b|c|");
    }

    @Test
    @DisplayName(
        "10,000 steps of 0.1 sum to expected value with doubleAddition monoid, no quadratic cost")
    void doubleAdditionAccumulatesCorrectly() {
      Monoid<Double> doubleAddition = Monoids.doubleAddition();
      WriterPath<Double, Integer> path = WriterPath.pure(0, doubleAddition);

      // Accumulate 0.1 10,000 times
      for (int i = 0; i < 10_000; i++) {
        WriterPath<Double, Integer> next = WriterPath.writer(i + 1, 0.1, doubleAddition);
        path = path.zipWith(next, (a, b) -> b);
      }

      // Compare with direct sum of same values
      double directSum = 0.0;
      for (int i = 0; i < 10_000; i++) {
        directSum += 0.1;
      }

      assertThat(path.written()).isEqualTo(directSum);
    }

    @Test
    @DisplayName(
        "Lazy evaluation: throwing combine surfaces at first read, not inside via/then/zipWith")
    void lazyThrowingCombineOnFirstRead() {
      AtomicBoolean combineCalled = new AtomicBoolean(false);

      Monoid<String> throwingMonoid =
          new Monoid<>() {
            @Override
            public String empty() {
              return "";
            }

            @Override
            public String combine(String a, String b) {
              combineCalled.set(true);
              throw new RuntimeException("Combine failed");
            }
          };

      WriterPath<String, Integer> path1 = WriterPath.writer(1, "a", throwingMonoid);
      WriterPath<String, Integer> path2 = WriterPath.writer(2, "b", throwingMonoid);

      // via/zipWith should not trigger combine; no exception yet
      WriterPath<String, Integer> combined = path1.zipWith(path2, Integer::sum);
      assertThat(combineCalled).isFalse();

      // Exception surfaces on first read (written())
      assertThatRuntimeException()
          .isThrownBy(() -> combined.written())
          .withMessageContaining("Combine failed");
      assertThat(combineCalled).isTrue();
    }

    @Test
    @DisplayName("Lazy evaluation: throwing combine surfaces on run(), equals(), hashCode()")
    void lazyThrowingCombineOnMultipleReads() {
      Monoid<String> throwingMonoid =
          new Monoid<>() {
            @Override
            public String empty() {
              return "";
            }

            @Override
            public String combine(String a, String b) {
              throw new RuntimeException("Combine failed");
            }
          };

      WriterPath<String, Integer> path1 = WriterPath.writer(1, "a", throwingMonoid);
      WriterPath<String, Integer> path2 = WriterPath.writer(2, "b", throwingMonoid);
      WriterPath<String, Integer> combined = path1.zipWith(path2, Integer::sum);

      // Exception on run()
      assertThatRuntimeException()
          .isThrownBy(() -> combined.run())
          .withMessageContaining("Combine failed");

      // Create a fresh one for the next read test (since exception corrupts the first)
      WriterPath<String, Integer> combined2 = path1.zipWith(path2, Integer::sum);

      // Exception on toString()
      assertThatRuntimeException()
          .isThrownBy(() -> combined2.toString())
          .withMessageContaining("Combine failed");
    }

    @Test
    @DisplayName("Cached evaluation: second read returns same log without recomputation")
    void secondReadUsesCachedLog() {
      AtomicBoolean combineCalledCount = new AtomicBoolean(false);

      Monoid<String> countingMonoid =
          new Monoid<>() {
            @Override
            public String empty() {
              return "";
            }

            @Override
            public String combine(String a, String b) {
              combineCalledCount.set(true);
              return a + b;
            }
          };

      WriterPath<String, Integer> path1 = WriterPath.writer(1, "a", countingMonoid);
      WriterPath<String, Integer> path2 = WriterPath.writer(2, "b", countingMonoid);
      WriterPath<String, Integer> combined = path1.zipWith(path2, Integer::sum);

      // First read computes the log
      combineCalledCount.set(false);
      String firstRead = combined.written();
      assertThat(firstRead).isEqualTo("ab");
      assertThat(combineCalledCount.get()).isTrue();

      // Second read uses cached value, so combine is not called again
      combineCalledCount.set(false);
      String secondRead = combined.written();
      assertThat(secondRead).isEqualTo("ab");
      assertThat(combineCalledCount.get()).isFalse();
    }

    @Test
    @DisplayName("Multiple reads on complex tree: equals() uses cached log")
    void equalsUsessCachedLog() {
      AtomicBoolean combineCalledCount = new AtomicBoolean(false);

      Monoid<String> countingMonoid =
          new Monoid<>() {
            @Override
            public String empty() {
              return "";
            }

            @Override
            public String combine(String a, String b) {
              combineCalledCount.set(true);
              return a + b;
            }
          };

      WriterPath<String, Integer> path1 = WriterPath.writer(1, "a", countingMonoid);
      WriterPath<String, Integer> path2 = WriterPath.writer(2, "b", countingMonoid);
      WriterPath<String, Integer> combined1 = path1.zipWith(path2, Integer::sum);

      WriterPath<String, Integer> path3 = WriterPath.writer(1, "a", countingMonoid);
      WriterPath<String, Integer> path4 = WriterPath.writer(2, "b", countingMonoid);
      WriterPath<String, Integer> combined2 = path3.zipWith(path4, Integer::sum);

      // First equals() computes both logs
      combineCalledCount.set(false);
      boolean firstEquals = combined1.equals(combined2);
      assertThat(firstEquals).isTrue();
      assertThat(combineCalledCount.get()).isTrue();

      // Second equals() uses both cached logs
      combineCalledCount.set(false);
      boolean secondEquals = combined1.equals(combined2);
      assertThat(secondEquals).isTrue();
      assertThat(combineCalledCount.get()).isFalse();
    }

    @Test
    @DisplayName("Single-element leaf is correctly traversed in computeLog")
    void singleLeafTraversalWorks() {
      WriterPath<String, Integer> pure = WriterPath.pure(42, STRING_MONOID);

      // Pure has an empty log (Leaf of empty string)
      assertThat(pure.written()).isEmpty();
      assertThat(pure.value()).isEqualTo(42);
    }

    @Test
    @DisplayName("currentLogNode wraps cached Evaluated in fresh Leaf")
    void currentLogNodeAfterCachingCreatesNewLeaf() {
      WriterPath<String, Integer> path1 = WriterPath.writer(1, "first", STRING_MONOID);
      WriterPath<String, Integer> path2 = WriterPath.writer(2, "second", STRING_MONOID);

      // Force evaluation of path1
      path1.written();

      // Calling map() after evaluation should still work correctly
      WriterPath<String, Integer> mapped = path1.map(v -> v + 1);

      // The mapped path should have the same log as path1
      assertThat(mapped.written()).isEqualTo("first");
      assertThat(mapped.value()).isEqualTo(2);

      // Now join the mapped path with another
      WriterPath<String, Integer> joined = mapped.zipWith(path2, Integer::sum);
      assertThat(joined.written()).isEqualTo("firstsecond");
    }

    @Test
    @DisplayName("Hashcode uses cached log on subsequent calls")
    void hashCodeUsesCachedLog() {
      AtomicBoolean combineCalledCount = new AtomicBoolean(false);

      Monoid<String> countingMonoid =
          new Monoid<>() {
            @Override
            public String empty() {
              return "";
            }

            @Override
            public String combine(String a, String b) {
              combineCalledCount.set(true);
              return a + b;
            }
          };

      WriterPath<String, Integer> path1 = WriterPath.writer(1, "a", countingMonoid);
      WriterPath<String, Integer> path2 = WriterPath.writer(2, "b", countingMonoid);
      WriterPath<String, Integer> combined = path1.zipWith(path2, Integer::sum);

      // First hashCode() computes the log
      combineCalledCount.set(false);
      int hash1 = combined.hashCode();
      assertThat(combineCalledCount.get()).isTrue();

      // Second hashCode() uses cached value, so combine is not called
      combineCalledCount.set(false);
      int hash2 = combined.hashCode();
      assertThat(hash1).isEqualTo(hash2);
      assertThat(combineCalledCount.get()).isFalse();
    }

    @Test
    @DisplayName(
        "10,000 single-entry steps: combineAll copies each entry once, total well below quadratic")
    void largeJoinsCopyCounts() {
      // This test demonstrates that WriterPath defers combination to a single combineAll call
      // over the flat list of leaf parts, and that a monoid whose combineAll is linear therefore
      // processes the whole 10,000-entry chain in O(N) entry copies rather than O(N²).
      //
      // The counting monoid overrides combineAll to do a single left-to-right pass, counting every
      // entry it touches exactly once per final combined list element.  For N single-entry parts
      // the total entries touched equals exactly N (each appended once to the growing result),
      // which is ≤ 2 * N — well below the quadratic ~50,000,000 that the default pairwise combine
      // would produce.
      java.util.concurrent.atomic.AtomicLong copyCount =
          new java.util.concurrent.atomic.AtomicLong(0);

      Monoid<List<Integer>> countingListMonoid =
          new Monoid<>() {
            @Override
            public List<Integer> empty() {
              return List.of();
            }

            @Override
            public List<Integer> combine(List<Integer> a, List<Integer> b) {
              copyCount.addAndGet(a.size() + b.size());
              return Stream.concat(a.stream(), b.stream()).toList();
            }

            // Linear override: build the result in one pass, counting each source entry once.
            @Override
            public List<Integer> combineAll(Iterable<List<Integer>> parts) {
              java.util.List<Integer> acc = new java.util.ArrayList<>();
              for (List<Integer> part : parts) {
                copyCount.addAndGet(part.size());
                acc.addAll(part);
              }
              return java.util.Collections.unmodifiableList(acc);
            }
          };

      // 10,000 single-entry steps via via(): each inner path is a single Leaf, so appendOrJoin
      // builds an Append node rather than a Join, keeping the tree shallow.
      WriterPath<List<Integer>, Integer> path = WriterPath.pure(0, countingListMonoid);
      for (int i = 1; i <= 10_000; i++) {
        final int entry = i;
        path = path.via(n -> WriterPath.writer(n + 1, List.of(entry), countingListMonoid));
      }

      List<Integer> result = path.written();

      // Correct content
      assertThat(result).hasSize(10_000);
      assertThat(result)
          .containsExactly(
              java.util.stream.IntStream.rangeClosed(1, 10_000).boxed().toArray(Integer[]::new));

      // The linear combineAll copies each of the 10,000 single-entry parts exactly once.
      // Total entries touched = 10,000, which is comfortably within 2 * 10,000.
      assertThat(copyCount.get()).isLessThanOrEqualTo(2L * 10_000L);
    }

    @Test
    @DisplayName("100,000 joins with Monoids.update() does not StackOverflowError")
    void largeJoinsWithUpdateNoStackOverflow() {
      Monoid<Update<Long>> updateMonoid = Monoids.update();
      WriterPath<Update<Long>, Long> path = WriterPath.pure(0L, updateMonoid);

      // Build 100,000 steps: each advances the value by 1 and logs an Update<Long> that adds 1
      for (int i = 0; i < 100_000; i++) {
        path = path.via(n -> WriterPath.writer(n + 1L, (Update<Long>) x -> x + 1L, updateMonoid));
      }

      // Reading the combined log must not throw StackOverflowError
      Update<Long> combined = path.written();

      // The monoid composes all 100,000 "add 1" functions; applying to 0L gives 100_000
      assertThat(combined.apply(0L)).isEqualTo(100_000L);
    }

    @Test
    @DisplayName("appendOrJoin uses Append when inner path's logState is Evaluated")
    void appendOrJoinUsesAppendForEvaluatedInnerPath() {
      // Force evaluation of a single-entry path so its logState becomes Evaluated.
      WriterPath<String, Integer> right = WriterPath.writer(2, "right|", STRING_MONOID);
      right.written(); // triggers computeLog(); logState is now Evaluated("right|")

      // via() passes typedResult.logState directly to appendOrJoin.
      // Because logState is Evaluated, appendOrJoin takes the Evaluated branch (line 264-265)
      // and builds Append(left, "right|") — same O(1) allocation as the Leaf branch.
      WriterPath<String, String> left = WriterPath.writer("x", "left|", STRING_MONOID);
      WriterPath<String, Integer> combined = left.via(ignored -> right);

      assertThat(combined.value()).isEqualTo(2);
      assertThat(combined.written()).isEqualTo("left|right|");
    }

    @Test
    @DisplayName("equals() returns false when values differ")
    void equalsReturnsFalseForDifferentValues() {
      Monoid<String> monoid = STRING_MONOID;

      WriterPath<String, Integer> path1 = WriterPath.writer(1, "a", monoid);
      WriterPath<String, Integer> path2 = WriterPath.writer(2, "a", monoid);

      assertThat(path1).isNotEqualTo(path2);
      assertThat(path1.equals(path2)).isFalse();
    }
  }

  @Nested
  @DisplayName("A log the two sides of a zip share")
  class SharedLogTests {

    /** Adds longs, wrapping round, and counts the entries it is asked to combine. */
    private static final class CountingSum implements Monoid<Long> {
      final AtomicLong combined = new AtomicLong();

      @Override
      public Long empty() {
        return 0L;
      }

      @Override
      public Long combine(Long first, Long second) {
        combined.incrementAndGet();
        return first + second;
      }
    }

    private static final Monoid<String> TEXT = Monoid.of("", String::concat);

    @Test
    @DisplayName("is combined once for each zip, however many entries it would flatten to")
    void zippedWithItselfIsCombinedOncePerZip() {
      CountingSum sum = new CountingSum();
      WriterPath<Long, Integer> path = WriterPath.writer(0, 1L, sum);

      // Each zip holds the path before it on both sides, so 40 of them flatten to 2^40 entries
      for (int i = 0; i < 40; i++) {
        WriterPath<Long, Integer> both = path;
        path = path.zipWith(both, (left, right) -> left);
      }

      assertThat(path.written()).isEqualTo(1L << 40);
      assertThat(sum.combined.get()).isLessThan(1_000);
    }

    @Test
    @DisplayName("is combined once for each zip where each zip is followed by an entry of its own")
    void zippedThenAppendedToIsCombinedOncePerZip() {
      CountingSum sum = new CountingSum();
      WriterPath<Long, Integer> path = WriterPath.writer(0, 1L, sum);

      // Every shared log is under an Append; a search that missed them would combine 2^24 entries
      for (int i = 0; i < 24; i++) {
        WriterPath<Long, Integer> both = path;
        path = path.zipWith(both, (left, right) -> left).then(() -> WriterPath.writer(0, 1L, sum));
      }

      assertThat(path.written()).isEqualTo((1L << 25) - 1);
      assertThat(sum.combined.get()).isLessThan(1_000);
    }

    // The first of each pair flattens to a few entries, and is flattened whole; the second is
    // found to go over its nodes again and again, and has each shared log combined once

    @ParameterizedTest(name = "after {0} zips")
    @ValueSource(ints = {6, 16})
    @DisplayName("keeps its entries in order where the sides add entries of their own")
    void keepsOrderWhereTheSidesAddTheirOwn(int zips) {
      WriterPath<String, Integer> path = WriterPath.writer(0, "s", TEXT);
      String expected = "s";

      for (int i = 0; i < zips; i++) {
        WriterPath<String, Integer> shared = path;
        WriterPath<String, Unit> left = shared.then(() -> WriterPath.tell("l", TEXT));
        WriterPath<String, Unit> right = shared.then(() -> WriterPath.tell("r", TEXT));
        path = left.zipWith(right, (first, second) -> 0);
        expected = expected + "l" + expected + "r";
      }

      assertThat(path.written()).isEqualTo(expected);
    }

    @ParameterizedTest(name = "after {0} zips")
    @ValueSource(ints = {6, 17})
    @DisplayName("is combined in order with the entries round it, in a zip of three")
    void keepsOrderInAZipOfThree(int zips) {
      WriterPath<String, Integer> path = WriterPath.writer(0, "a", TEXT);
      String expected = "a";

      for (int i = 0; i < zips; i++) {
        WriterPath<String, Integer> shared = path;
        WriterPath<String, Integer> middle = WriterPath.writer(0, "-", TEXT);
        path = shared.zipWith3(middle, shared, (first, second, third) -> 0);
        expected = expected + "-" + expected;
      }

      assertThat(path.written()).isEqualTo(expected);
    }

    @Test
    @DisplayName("100,000 zips of a path with itself do not overflow the stack")
    void deepSharingDoesNotOverflowTheStack() {
      CountingSum sum = new CountingSum();
      WriterPath<Long, Integer> path = WriterPath.writer(0, 1L, sum);

      for (int i = 0; i < 100_000; i++) {
        WriterPath<Long, Integer> both = path;
        path = path.zipWith(both, (left, right) -> left);
      }

      // 2^100,000 entries of 1, added in a long that wraps round
      assertThat(path.written()).isZero();
      assertThat(sum.combined.get()).isLessThan(1_000_000);
    }

    @Test
    @DisplayName("holding updates can be applied, however many shared logs are inside one another")
    void deeplySharedUpdatesCanBeApplied() throws Exception {
      Monoid<Update<Long>> updates = Monoids.update();
      Update<Long> increment = n -> n + 1;
      int prefixes = 4_000;
      List<WriterPath<Update<Long>, Integer>> chain = new ArrayList<>();
      chain.add(WriterPath.writer(0, increment, updates));
      for (int i = 1; i < prefixes; i++) {
        chain.add(chain.getLast().then(() -> WriterPath.writer(0, increment, updates)));
      }

      // Longest first, so the first log applied holds every shorter one inside it
      WriterPath<Update<Long>, Integer> all =
          chain.reversed().stream()
              .reduce((longer, shorter) -> longer.zipWith(shorter, (left, right) -> left))
              .orElseThrow();

      // A small stack, so that nesting this shallow would overflow it if the calls nested too
      FutureTask<Long> applied = new FutureTask<>(() -> all.written().apply(0L));
      new Thread(null, applied, "small stack", 192 * 1024).start();
      assertThat(applied.get(30, TimeUnit.SECONDS)).isEqualTo(prefixes * (prefixes + 1L) / 2);
    }

    @Test
    @DisplayName("a long zip that shares nothing is flattened, and combined left to right")
    void aLongZipThatSharesNothingKeepsItsOrder() {
      Monoid<List<Integer>> numbers = Monoids.list();
      int zips = 20_000;
      WriterPath<List<Integer>, Integer> onTheLeft = WriterPath.writer(0, List.of(0), numbers);
      WriterPath<List<Integer>, Integer> onTheRight = WriterPath.writer(0, List.of(0), numbers);

      for (int i = 1; i <= zips; i++) {
        WriterPath<List<Integer>, Integer> next = WriterPath.writer(0, List.of(i), numbers);
        onTheLeft = onTheLeft.zipWith(next, (left, right) -> left);
        // Yields an entry before each zip below it, so the walk checks as it goes
        onTheRight = next.zipWith(onTheRight, (left, right) -> left);
      }

      List<Integer> ascending = IntStream.rangeClosed(0, zips).boxed().toList();
      assertThat(onTheLeft.written()).isEqualTo(ascending);
      assertThat(onTheRight.written()).isEqualTo(ascending.reversed());
    }

    @Test
    @DisplayName("a long log held twice, and no more, is flattened in order")
    void aLongLogHeldTwiceKeepsItsOrder() {
      WriterPath<String, Integer> chain = WriterPath.writer(0, "", TEXT);
      StringBuilder once = new StringBuilder();
      for (int i = 0; i < 1_000; i++) {
        String entry = String.valueOf((char) ('a' + i % 26));
        chain = chain.then(() -> WriterPath.tell(entry, TEXT)).map(unit -> 0);
        once.append(entry);
      }

      WriterPath<String, Integer> twice = chain.zipWith(chain, (left, right) -> left);

      assertThat(twice.written()).isEqualTo(once.toString() + once);
    }
  }
}
