// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.reader_t;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.higherkindedj.hkt.instances.Witnesses.*;
import static org.higherkindedj.hkt.optional.OptionalKindHelper.OPTIONAL;
import static org.higherkindedj.hkt.reader_t.ReaderTKindHelper.READER_T;

import java.util.Optional;
import java.util.function.BiFunction;
import java.util.function.BiPredicate;
import java.util.function.Function;
import org.higherkindedj.hkt.Kind;
import org.higherkindedj.hkt.Monad;
import org.higherkindedj.hkt.instances.Instances;
import org.higherkindedj.hkt.laws.ApplicativeLaws;
import org.higherkindedj.hkt.laws.FunctorLaws;
import org.higherkindedj.hkt.laws.MonadLaws;
import org.higherkindedj.hkt.optional.OptionalKind;
import org.higherkindedj.hkt.test.contract.Category;
import org.higherkindedj.hkt.test.contract.TypeClassContract;
import org.higherkindedj.hkt.test.fixtures.TypeClassTestBase;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

@DisplayName("ReaderTMonad Complete Test Suite ")
// (Outer: OptionalKind.Witness, Environment: String)
class ReaderTMonadTest
    extends TypeClassTestBase<ReaderTKind.Witness<OptionalKind.Witness, String>, Integer, String> {

  private Monad<OptionalKind.Witness> outerMonad = Instances.monadError(optional());
  private Monad<ReaderTKind.Witness<OptionalKind.Witness, String>> readerTMonad =
      Instances.readerT(outerMonad);

  private final String testEnvironment = "test-env";

  @BeforeEach
  void setUpMonad() {
    outerMonad = Instances.monadError(optional());
    readerTMonad = Instances.readerT(outerMonad);
  }

  private <A> Optional<A> unwrapKindToOptional(
      Kind<ReaderTKind.Witness<OptionalKind.Witness, String>, A> kind) {
    var readerT = READER_T.narrow(kind);
    Kind<OptionalKind.Witness, A> outerKind = readerT.run().apply(testEnvironment);
    return OPTIONAL.narrow(outerKind);
  }

  private <A> Kind<ReaderTKind.Witness<OptionalKind.Witness, String>, A> readerT(A value) {
    return READER_T.widen(ReaderT.reader(outerMonad, _ -> value));
  }

  private <A> Kind<ReaderTKind.Witness<OptionalKind.Witness, String>, A> emptyT() {
    Kind<OptionalKind.Witness, A> emptyOuter = OPTIONAL.widen(Optional.empty());
    return READER_T.widen(ReaderT.liftF(outerMonad, emptyOuter));
  }

  private <A> Kind<ReaderTKind.Witness<OptionalKind.Witness, String>, A> fromEnv(
      Function<String, A> f) {
    return READER_T.widen(ReaderT.reader(outerMonad, f));
  }

  // TypeClassTestBase implementations
  @Override
  protected Kind<ReaderTKind.Witness<OptionalKind.Witness, String>, Integer> createValidKind() {
    return readerT(10);
  }

  @Override
  protected Kind<ReaderTKind.Witness<OptionalKind.Witness, String>, Integer> createValidKind2() {
    return readerT(20);
  }

  @Override
  protected Function<Integer, String> createValidMapper() {
    return Object::toString;
  }

  @Override
  protected BiPredicate<
          Kind<ReaderTKind.Witness<OptionalKind.Witness, String>, ?>,
          Kind<ReaderTKind.Witness<OptionalKind.Witness, String>, ?>>
      createEqualityChecker() {
    return ReaderTLawFixtures.EQ;
  }

  @Override
  protected Function<Integer, Kind<ReaderTKind.Witness<OptionalKind.Witness, String>, String>>
      createValidFlatMapper() {
    return i -> readerT("v" + i);
  }

  @Override
  protected Kind<ReaderTKind.Witness<OptionalKind.Witness, String>, Function<Integer, String>>
      createValidFunctionKind() {
    return readerT(Object::toString);
  }

  @Override
  protected BiFunction<Integer, Integer, String> createValidCombiningFunction() {
    return (a, b) -> a + "+" + b;
  }

  @Override
  protected Integer createTestValue() {
    return 5;
  }

  @Override
  protected Function<Integer, Kind<ReaderTKind.Witness<OptionalKind.Witness, String>, String>>
      createTestFunction() {
    return i -> readerT("v" + i);
  }

  @Override
  protected Function<String, Kind<ReaderTKind.Witness<OptionalKind.Witness, String>, String>>
      createChainFunction() {
    return s -> readerT(s + "!");
  }

  /**
   * {@link Category#EXCEPTIONS} is omitted: the generic contract asserts that {@code map}/{@code
   * flatMap} <em>propagate</em> a thrown function exception immediately, but a {@code ReaderT} is
   * lazy — the exception surfaces only when the reader is run against an environment. That deferral
   * is exercised by the type-specific {@code flatMap_withThrowingFunction} test.
   */
  @Test
  @DisplayName(
      "Monad contract — operations & validations (laws verified in the *LawTests below; ReaderT"
          + " defers exceptions)")
  void monadContract() {
    TypeClassContract.<ReaderTKind.Witness<OptionalKind.Witness, String>>monad(ReaderTMonad.class)
        .<Integer>instance(readerTMonad)
        .<String>withKind(validKind)
        .withMonadOperations(
            validKind2,
            validMapper,
            validFlatMapper,
            validFunctionKind,
            validCombiningFunction,
            equalityChecker)
        .verifyOnly(Category.OPERATIONS, Category.VALIDATIONS);
  }

  @Nested
  @DisplayName("Functor Operations")
  class FunctorOperationTests {

    @Test
    @DisplayName("map should apply function to value")
    void map_shouldApplyFunction() {
      Kind<ReaderTKind.Witness<OptionalKind.Witness, String>, Integer> input = readerT(10);
      Kind<ReaderTKind.Witness<OptionalKind.Witness, String>, String> result =
          readerTMonad.map(Object::toString, input);

      assertThat(unwrapKindToOptional(result)).isPresent().contains("10");
    }

    @Test
    @DisplayName("map should propagate empty outer monad")
    void map_shouldPropagateEmpty() {
      Kind<ReaderTKind.Witness<OptionalKind.Witness, String>, Integer> input = emptyT();
      Kind<ReaderTKind.Witness<OptionalKind.Witness, String>, String> result =
          readerTMonad.map(Object::toString, input);

      assertThat(unwrapKindToOptional(result)).isEmpty();
    }

    @Test
    @DisplayName("map should have access to environment")
    void map_shouldAccessEnvironment() {
      Kind<ReaderTKind.Witness<OptionalKind.Witness, String>, String> input = fromEnv(env -> env);
      Kind<ReaderTKind.Witness<OptionalKind.Witness, String>, Integer> result =
          readerTMonad.map(String::length, input);

      assertThat(unwrapKindToOptional(result)).isPresent().contains(testEnvironment.length());
    }
  }

  @Nested
  @DisplayName("Applicative Operations")
  class ApplicativeOperationTests {

    @Test
    @DisplayName("of should create ReaderT with value")
    void of_shouldCreateReaderT() {
      Kind<ReaderTKind.Witness<OptionalKind.Witness, String>, Integer> result = readerTMonad.of(42);

      assertThat(unwrapKindToOptional(result)).isPresent().contains(42);
    }

    @Test
    @DisplayName("of should ignore environment")
    void of_shouldIgnoreEnvironment() {
      Kind<ReaderTKind.Witness<OptionalKind.Witness, String>, Integer> result = readerTMonad.of(42);

      // Test with different environment
      ReaderT<OptionalKind.Witness, String, Integer> readerT = READER_T.narrow(result);
      Optional<Integer> withDifferentEnv = OPTIONAL.narrow(readerT.run().apply("different-env"));

      assertThat(withDifferentEnv).isPresent().contains(42);
    }

    @Test
    @DisplayName("ap should apply function to value")
    void ap_shouldApplyFunction() {
      Function<Integer, String> func = i -> "Result:" + (i * 2);
      Kind<ReaderTKind.Witness<OptionalKind.Witness, String>, Function<Integer, String>> ff =
          readerT(func);
      Kind<ReaderTKind.Witness<OptionalKind.Witness, String>, Integer> fa = readerT(10);

      var result = readerTMonad.ap(ff, fa);

      assertThat(unwrapKindToOptional(result)).isPresent().contains("Result:20");
    }

    @Test
    @DisplayName("ap should propagate empty function")
    void ap_shouldPropagateEmptyFunction() {
      Kind<ReaderTKind.Witness<OptionalKind.Witness, String>, Function<Integer, String>> ff =
          emptyT();
      Kind<ReaderTKind.Witness<OptionalKind.Witness, String>, Integer> fa = readerT(10);

      var result = readerTMonad.ap(ff, fa);

      assertThat(unwrapKindToOptional(result)).isEmpty();
    }

    @Test
    @DisplayName("ap should propagate empty value")
    void ap_shouldPropagateEmptyValue() {
      Function<Integer, String> func = i -> "Result:" + i;
      Kind<ReaderTKind.Witness<OptionalKind.Witness, String>, Function<Integer, String>> ff =
          readerT(func);
      Kind<ReaderTKind.Witness<OptionalKind.Witness, String>, Integer> fa = emptyT();

      var result = readerTMonad.ap(ff, fa);

      assertThat(unwrapKindToOptional(result)).isEmpty();
    }

    @Test
    @DisplayName("ap should share environment between function and value")
    void ap_shouldShareEnvironment() {
      Kind<ReaderTKind.Witness<OptionalKind.Witness, String>, Function<Integer, String>> ff =
          fromEnv(env -> i -> env + ":" + i);
      Kind<ReaderTKind.Witness<OptionalKind.Witness, String>, Integer> fa = fromEnv(String::length);

      var result = readerTMonad.ap(ff, fa);

      assertThat(unwrapKindToOptional(result))
          .isPresent()
          .contains(testEnvironment + ":" + testEnvironment.length());
    }
  }

  @Nested
  @DisplayName("Monad Operations")
  class MonadOperationTests {

    @Test
    @DisplayName("flatMap should apply function returning ReaderT")
    void flatMap_shouldApplyFunction() {
      var initial = readerT(10);
      Function<Integer, Kind<ReaderTKind.Witness<OptionalKind.Witness, String>, String>> func =
          i -> readerT("Value:" + i);

      var result = readerTMonad.flatMap(func, initial);

      assertThat(unwrapKindToOptional(result)).isPresent().contains("Value:10");
    }

    @Test
    @DisplayName("flatMap should propagate empty outer monad")
    void flatMap_shouldPropagateEmpty() {
      Kind<ReaderTKind.Witness<OptionalKind.Witness, String>, Integer> initial = emptyT();
      Function<Integer, Kind<ReaderTKind.Witness<OptionalKind.Witness, String>, String>> func =
          i -> readerT("Value:" + i);

      var result = readerTMonad.flatMap(func, initial);

      assertThat(unwrapKindToOptional(result)).isEmpty();
    }

    @Test
    @DisplayName("flatMap should handle function returning empty")
    void flatMap_shouldHandleFunctionReturningEmpty() {
      var initial = readerT(10);
      Function<Integer, Kind<ReaderTKind.Witness<OptionalKind.Witness, String>, String>> func =
          _ -> emptyT();

      var result = readerTMonad.flatMap(func, initial);

      assertThat(unwrapKindToOptional(result)).isEmpty();
    }

    @Test
    @DisplayName("flatMap should share environment")
    void flatMap_shouldShareEnvironment() {
      Kind<ReaderTKind.Witness<OptionalKind.Witness, String>, String> initial = fromEnv(env -> env);
      Function<String, Kind<ReaderTKind.Witness<OptionalKind.Witness, String>, Integer>> func =
          s -> fromEnv(env -> s.length() + env.length());

      var result = readerTMonad.flatMap(func, initial);

      assertThat(unwrapKindToOptional(result)).isPresent().contains(testEnvironment.length() * 2);
    }

    @Test
    @DisplayName("flatMap should compose multiple operations")
    void flatMap_shouldComposeOperations() {
      var initial = readerT(5);
      Function<Integer, Kind<ReaderTKind.Witness<OptionalKind.Witness, String>, Integer>> double1 =
          i -> readerT(i * 2);
      Function<Integer, Kind<ReaderTKind.Witness<OptionalKind.Witness, String>, Integer>> add10 =
          i -> readerT(i + 10);

      var result = readerTMonad.flatMap(add10, readerTMonad.flatMap(double1, initial));

      assertThat(unwrapKindToOptional(result)).isPresent().contains(20);
    }
  }

  @Nested
  @DisplayName("Functor Laws")
  class FunctorLawTests {

    @ParameterizedTest(name = "identity holds on {0}")
    @MethodSource("org.higherkindedj.hkt.reader_t.ReaderTLawFixtures#kinds")
    void identity(
        String label, Kind<ReaderTKind.Witness<OptionalKind.Witness, String>, Integer> fa) {
      FunctorLaws.assertIdentity(readerTMonad, fa, equalityChecker);
    }

    @ParameterizedTest(name = "composition holds on {0}")
    @MethodSource("org.higherkindedj.hkt.reader_t.ReaderTLawFixtures#kinds")
    void composition(
        String label, Kind<ReaderTKind.Witness<OptionalKind.Witness, String>, Integer> fa) {
      FunctorLaws.assertComposition(readerTMonad, fa, validMapper, secondMapper, equalityChecker);
    }
  }

  @Nested
  @DisplayName("Applicative Laws")
  class ApplicativeLawTests {

    @ParameterizedTest(name = "identity holds on {0}")
    @MethodSource("org.higherkindedj.hkt.reader_t.ReaderTLawFixtures#kinds")
    void identity(
        String label, Kind<ReaderTKind.Witness<OptionalKind.Witness, String>, Integer> w) {
      ApplicativeLaws.assertIdentity(readerTMonad, w, equalityChecker);
    }

    @ParameterizedTest(name = "homomorphism holds on value {0}")
    @MethodSource("org.higherkindedj.hkt.reader_t.ReaderTLawFixtures#values")
    void homomorphism(Integer value) {
      ApplicativeLaws.assertHomomorphism(readerTMonad, value, validMapper, equalityChecker);
    }

    @ParameterizedTest(name = "interchange holds on value {0}")
    @MethodSource("org.higherkindedj.hkt.reader_t.ReaderTLawFixtures#values")
    void interchange(Integer value) {
      ApplicativeLaws.assertInterchange(readerTMonad, validFunctionKind, value, equalityChecker);
    }

    @ParameterizedTest(name = "composition holds on {0}")
    @MethodSource("org.higherkindedj.hkt.reader_t.ReaderTLawFixtures#kinds")
    void composition(
        String label, Kind<ReaderTKind.Witness<OptionalKind.Witness, String>, Integer> w) {
      Kind<ReaderTKind.Witness<OptionalKind.Witness, String>, Function<String, String>> u =
          readerT(secondMapper);
      ApplicativeLaws.assertComposition(readerTMonad, u, validFunctionKind, w, equalityChecker);
    }
  }

  @Nested
  @DisplayName("Monad Laws")
  class MonadLawTests {

    @ParameterizedTest(name = "left identity holds on value {0}")
    @MethodSource("org.higherkindedj.hkt.reader_t.ReaderTLawFixtures#values")
    void leftIdentity(Integer value) {
      MonadLaws.assertLeftIdentity(readerTMonad, value, testFunction, equalityChecker);
    }

    @ParameterizedTest(name = "right identity holds on {0}")
    @MethodSource("org.higherkindedj.hkt.reader_t.ReaderTLawFixtures#kinds")
    void rightIdentity(
        String label, Kind<ReaderTKind.Witness<OptionalKind.Witness, String>, Integer> m) {
      MonadLaws.assertRightIdentity(readerTMonad, m, equalityChecker);
    }

    @ParameterizedTest(name = "associativity holds on {0}")
    @MethodSource("org.higherkindedj.hkt.reader_t.ReaderTLawFixtures#kinds")
    void associativity(
        String label, Kind<ReaderTKind.Witness<OptionalKind.Witness, String>, Integer> m) {
      MonadLaws.assertAssociativity(readerTMonad, m, testFunction, chainFunction, equalityChecker);
    }
  }

  @Nested
  @DisplayName("Edge Cases")
  class EdgeCaseTests {

    @Test
    @DisplayName("of refuses a null value at the call")
    @SuppressWarnings("DataFlowIssue") // null is passed deliberately to verify rejection
    void of_refusesNullValue() {
      assertThatNullPointerException()
          .isThrownBy(() -> readerTMonad.of(null))
          .withMessage("ReaderTMonad.of value cannot be null");
    }

    @Test
    @DisplayName("map and ap fail when their function returns null, whatever the outer monad does")
    @SuppressWarnings("NullableProblems") // the function deliberately returns null
    void mapAndApRefuseANullResult() {
      Function<Integer, @Nullable String> nullFunc = _ -> null;
      Kind<ReaderTKind.Witness<OptionalKind.Witness, String>, String> mapped =
          readerTMonad.map(nullFunc, validKind);
      Kind<ReaderTKind.Witness<OptionalKind.Witness, String>, String> applied =
          readerTMonad.ap(readerTMonad.of(nullFunc), validKind);

      assertThatNullPointerException()
          .isThrownBy(() -> unwrapKindToOptional(mapped))
          .withMessage("f must not return null");
      assertThatNullPointerException()
          .isThrownBy(() -> unwrapKindToOptional(applied))
          .withMessage("f must not return null");
    }

    @Test
    @DisplayName("flatMap with function throwing exception")
    void flatMap_withThrowingFunction() {
      RuntimeException testEx = new RuntimeException("Test exception");
      Function<Integer, Kind<ReaderTKind.Witness<OptionalKind.Witness, String>, String>>
          throwingFunc =
              _ -> {
                throw testEx;
              };

      assertThatThrownBy(
              () -> {
                Kind<ReaderTKind.Witness<OptionalKind.Witness, String>, String> result =
                    readerTMonad.flatMap(throwingFunc, validKind);
                unwrapKindToOptional(result);
              })
          .isSameAs(testEx);
    }

    @Test
    @DisplayName("environment can be different types")
    void environment_canBeDifferentTypes() {
      Kind<ReaderTKind.Witness<OptionalKind.Witness, Integer>, String> readerTWithIntEnv =
          READER_T.widen(ReaderT.reader(outerMonad, (Integer env) -> "Length:" + env));

      // Apply with integer environment
      ReaderT<OptionalKind.Witness, Integer, String> narrowed = READER_T.narrow(readerTWithIntEnv);
      Optional<String> result = OPTIONAL.narrow(narrowed.run().apply(42));

      assertThat(result).isPresent().contains("Length:42");
    }

    @Test
    @DisplayName("multiple environments in composition")
    void multipleEnvironments_inComposition() {
      Kind<ReaderTKind.Witness<OptionalKind.Witness, String>, String> r1 =
          fromEnv(env -> env + "-1");
      Kind<ReaderTKind.Witness<OptionalKind.Witness, String>, String> r2 =
          fromEnv(env -> env + "-2");

      Function<String, Kind<ReaderTKind.Witness<OptionalKind.Witness, String>, String>> combine =
          s1 -> readerTMonad.map(s2 -> s1 + ":" + s2, r2);

      var result = readerTMonad.flatMap(combine, r1);

      assertThat(unwrapKindToOptional(result))
          .isPresent()
          .contains(testEnvironment + "-1:" + testEnvironment + "-2");
    }
  }
}
