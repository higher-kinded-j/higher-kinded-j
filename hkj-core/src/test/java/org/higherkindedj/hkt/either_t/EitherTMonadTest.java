// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.either_t;

import static org.assertj.core.api.Assertions.assertThatNullPointerException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.higherkindedj.hkt.assertions.EitherTAssert.assertThatEitherT;
import static org.higherkindedj.hkt.assertions.LazyAssert.assertThatLazy;
import static org.higherkindedj.hkt.either_t.EitherTKindHelper.EITHER_T;
import static org.higherkindedj.hkt.instances.Witnesses.*;
import static org.higherkindedj.hkt.optional.OptionalKindHelper.OPTIONAL;

import java.util.Optional;
import java.util.function.BiFunction;
import java.util.function.BiPredicate;
import java.util.function.Function;
import org.higherkindedj.hkt.Kind;
import org.higherkindedj.hkt.Monad;
import org.higherkindedj.hkt.MonadError;
import org.higherkindedj.hkt.Unit;
import org.higherkindedj.hkt.either.Either;
import org.higherkindedj.hkt.instances.Instances;
import org.higherkindedj.hkt.laws.ApplicativeLaws;
import org.higherkindedj.hkt.laws.FunctorLaws;
import org.higherkindedj.hkt.laws.MonadLaws;
import org.higherkindedj.hkt.lazy.LazyKind;
import org.higherkindedj.hkt.optional.OptionalKind;
import org.higherkindedj.hkt.test.contract.Category;
import org.higherkindedj.hkt.test.contract.TypeClassContract;
import org.higherkindedj.hkt.test.fixtures.TypeClassTestBase;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

@DisplayName("EitherTMonad Complete Test Suite")
// (Outer: OptionalKind.Witness, Left: TestError)
class EitherTMonadTest
    extends TypeClassTestBase<
        EitherTKind.Witness<OptionalKind.Witness, EitherTMonadTest.TestError>, Integer, String> {

  record TestError(String code) {}

  private MonadError<OptionalKind.Witness, Unit> outerMonad = Instances.monadError(optional());
  private MonadError<EitherTKind.Witness<OptionalKind.Witness, TestError>, TestError> eitherTMonad =
      Instances.eitherT(outerMonad);

  @BeforeEach
  void setUpMonad() {
    outerMonad = Instances.monadError(optional());
    eitherTMonad = Instances.eitherT(outerMonad);
  }

  private <A> Optional<Either<TestError, A>> unwrapOuterOptional(
      Kind<OptionalKind.Witness, Either<TestError, A>> kind) {
    return OPTIONAL.narrow(kind);
  }

  private <R> Kind<EitherTKind.Witness<OptionalKind.Witness, TestError>, R> rightT(R value) {
    return EITHER_T.widen(EitherT.right(outerMonad, value));
  }

  private <R> Kind<EitherTKind.Witness<OptionalKind.Witness, TestError>, R> leftT(
      String errorCode) {
    return EITHER_T.widen(EitherT.left(outerMonad, new TestError(errorCode)));
  }

  private <R> Kind<EitherTKind.Witness<OptionalKind.Witness, TestError>, R> emptyT() {
    Kind<OptionalKind.Witness, Either<TestError, R>> emptyOuter = OPTIONAL.widen(Optional.empty());
    return EITHER_T.widen(EitherT.fromKind(emptyOuter));
  }

  // TypeClassTestBase implementations
  @Override
  protected Kind<EitherTKind.Witness<OptionalKind.Witness, TestError>, Integer> createValidKind() {
    return rightT(10);
  }

  @Override
  protected Kind<EitherTKind.Witness<OptionalKind.Witness, TestError>, Integer> createValidKind2() {
    return rightT(20);
  }

  @Override
  protected Function<Integer, String> createValidMapper() {
    return Object::toString;
  }

  @Override
  protected BiPredicate<
          Kind<EitherTKind.Witness<OptionalKind.Witness, TestError>, ?>,
          Kind<EitherTKind.Witness<OptionalKind.Witness, TestError>, ?>>
      createEqualityChecker() {
    return EitherTLawFixtures.EQ;
  }

  @Override
  protected Function<Integer, Kind<EitherTKind.Witness<OptionalKind.Witness, TestError>, String>>
      createValidFlatMapper() {
    return i -> rightT("v" + i);
  }

  @Override
  protected Kind<EitherTKind.Witness<OptionalKind.Witness, TestError>, Function<Integer, String>>
      createValidFunctionKind() {
    return rightT(Object::toString);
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
  protected Function<Integer, Kind<EitherTKind.Witness<OptionalKind.Witness, TestError>, String>>
      createTestFunction() {
    return i -> rightT("v" + i);
  }

  @Override
  protected Function<String, Kind<EitherTKind.Witness<OptionalKind.Witness, TestError>, String>>
      createChainFunction() {
    return s -> rightT(s + "!");
  }

  /**
   * EitherT over the eager {@code Optional} inner monad <em>propagates</em> a thrown function
   * exception, so the contract includes {@link Category#EXCEPTIONS}. {@link Category#VALIDATIONS}
   * <em>is</em> run: {@code EitherTMonad} now overrides {@code recoverWith} to reject a null
   * fallback eagerly (regardless of {@code ma}'s state), matching {@code Either}/{@code Maybe}. The
   * {@link TestError} Left type and the MonadError-specific behaviour, including per-method message
   * assertions, are exercised by {@link MonadErrorOperationTests}.
   */
  @Test
  @DisplayName(
      "MonadError contract — operations, validations & exceptions (laws in the *LawTests below)")
  void monadErrorContract() {
    Function<TestError, Kind<EitherTKind.Witness<OptionalKind.Witness, TestError>, Integer>>
        validHandler = _ -> rightT(0);
    Kind<EitherTKind.Witness<OptionalKind.Witness, TestError>, Integer> validFallback = rightT(-1);
    TypeClassContract.<EitherTKind.Witness<OptionalKind.Witness, TestError>, TestError>monadError(
            EitherTMonad.class)
        .<Integer>instance(eitherTMonad)
        .<String>withKind(validKind)
        .withMonadOperations(validMapper, validFlatMapper, validFunctionKind, equalityChecker)
        .withErrorHandling(validHandler, validFallback)
        .verifyOnly(Category.OPERATIONS, Category.VALIDATIONS, Category.EXCEPTIONS);
  }

  @Nested
  @DisplayName("Functor Operations")
  class FunctorOperationTests {

    @Test
    @DisplayName("map should apply function when Right")
    void map_shouldApplyFunctionWhenRight() {
      var input = rightT(10);
      var result = eitherTMonad.map(Object::toString, input);

      assertThatEitherT(result, EitherTMonadTest.this::unwrapOuterOptional)
          .isPresentRight()
          .hasRightValue("10");
    }

    @Test
    @DisplayName("map should propagate Left when Left")
    void map_shouldPropagateLeftWhenLeft() {
      var input = leftT("E1");
      var result = eitherTMonad.map(Object::toString, input);

      assertThatEitherT(result, EitherTMonadTest.this::unwrapOuterOptional)
          .isPresentLeft()
          .hasLeftValue(new TestError("E1"));
    }

    @Test
    @DisplayName("map should propagate empty outer monad")
    void map_shouldPropagateEmpty() {
      var input = emptyT();
      var result = eitherTMonad.map(Object::toString, input);

      assertThatEitherT(result, EitherTMonadTest.this::unwrapOuterOptional).isEmpty();
    }
  }

  @Nested
  @DisplayName("Applicative Operations")
  class ApplicativeOperationTests {

    final Function<Integer, String> multiplyToString = i -> "Res:" + (i * 2);

    @Test
    @DisplayName("ap: F<Right(func)> ap F<Right(val)> should apply function")
    void ap_FuncRight_ValRight_shouldApplyFunction() {
      Kind<EitherTKind.Witness<OptionalKind.Witness, TestError>, Function<Integer, String>> ff =
          rightT(multiplyToString);
      Kind<EitherTKind.Witness<OptionalKind.Witness, TestError>, Integer> fa = rightT(10);

      var result = eitherTMonad.ap(ff, fa);
      assertThatEitherT(result, EitherTMonadTest.this::unwrapOuterOptional)
          .isPresentRight()
          .hasRightValue("Res:20");
    }

    @Test
    @DisplayName("ap: F<Right(func)> ap F<Left(L_val)> should propagate val Left")
    void ap_FuncRight_ValLeft_shouldPropagateValLeft() {
      Kind<EitherTKind.Witness<OptionalKind.Witness, TestError>, Function<Integer, String>> ff =
          rightT(multiplyToString);
      Kind<EitherTKind.Witness<OptionalKind.Witness, TestError>, Integer> fa =
          leftT("VAL_LEFT_ERROR");

      var result = eitherTMonad.ap(ff, fa);
      assertThatEitherT(result, EitherTMonadTest.this::unwrapOuterOptional)
          .isPresentLeft()
          .hasLeftValue(new TestError("VAL_LEFT_ERROR"));
    }

    @Test
    @DisplayName("ap: F<Left(L_func)> ap F<Right(val)> should propagate func Left")
    void ap_FuncLeft_ValRight_shouldPropagateFuncLeft() {
      Kind<EitherTKind.Witness<OptionalKind.Witness, TestError>, Function<Integer, String>> ff =
          leftT("FUNC_LEFT_ERROR");
      Kind<EitherTKind.Witness<OptionalKind.Witness, TestError>, Integer> fa = rightT(10);

      var result = eitherTMonad.ap(ff, fa);
      assertThatEitherT(result, EitherTMonadTest.this::unwrapOuterOptional)
          .isPresentLeft()
          .hasLeftValue(new TestError("FUNC_LEFT_ERROR"));
    }

    @Test
    @DisplayName("ap: F<Left(L_func)> ap F<Left(L_val)> should propagate func Left")
    void ap_FuncLeft_ValLeft_shouldPropagateFuncLeft() {
      Kind<EitherTKind.Witness<OptionalKind.Witness, TestError>, Function<Integer, String>> ff =
          leftT("FUNC_LEFT_ERROR_DOMINATES");
      Kind<EitherTKind.Witness<OptionalKind.Witness, TestError>, Integer> fa =
          leftT("VAL_LEFT_ERROR_SECONDARY");

      var result = eitherTMonad.ap(ff, fa);
      assertThatEitherT(result, EitherTMonadTest.this::unwrapOuterOptional)
          .isPresentLeft()
          .hasLeftValue(new TestError("FUNC_LEFT_ERROR_DOMINATES"));
    }

    @Test
    @DisplayName("ap: F.empty (for function) ap F<Right(val)> should be outer empty")
    void ap_FuncOuterEmpty_ValRight_shouldBeOuterEmpty() {
      Kind<EitherTKind.Witness<OptionalKind.Witness, TestError>, Function<Integer, String>> ff =
          emptyT();
      Kind<EitherTKind.Witness<OptionalKind.Witness, TestError>, Integer> fa = rightT(10);

      var result = eitherTMonad.ap(ff, fa);
      assertThatEitherT(result, EitherTMonadTest.this::unwrapOuterOptional).isEmpty();
    }

    @Test
    @DisplayName("ap: F<Right(func)> ap F.empty (for value) should be outer empty")
    void ap_FuncRight_ValOuterEmpty_shouldBeOuterEmpty() {
      Kind<EitherTKind.Witness<OptionalKind.Witness, TestError>, Function<Integer, String>> ff =
          rightT(multiplyToString);
      Kind<EitherTKind.Witness<OptionalKind.Witness, TestError>, Integer> fa = emptyT();

      var result = eitherTMonad.ap(ff, fa);
      assertThatEitherT(result, EitherTMonadTest.this::unwrapOuterOptional).isEmpty();
    }

    @Test
    @DisplayName("ap: F<Right(function_throws)> ap F<Right(val)> should throw exception")
    void ap_FuncRightThrows_ValRight_shouldThrowException() {
      RuntimeException ex = new RuntimeException("Function apply crashed");
      Function<Integer, String> throwingFunc =
          _ -> {
            throw ex;
          };
      Kind<EitherTKind.Witness<OptionalKind.Witness, TestError>, Function<Integer, String>> ff =
          rightT(throwingFunc);
      Kind<EitherTKind.Witness<OptionalKind.Witness, TestError>, Integer> fa = rightT(10);

      assertThatThrownBy(() -> eitherTMonad.ap(ff, fa))
          .isInstanceOf(RuntimeException.class)
          .isSameAs(ex);
    }
  }

  @Nested
  @DisplayName("Monad Operations")
  class MonadOperationTests {

    @Test
    @DisplayName("flatMap: Initial Right, Function returns Right")
    void flatMap_initialRight_funcReturnsRight() {
      var initialRight = rightT(10);
      Function<Integer, Kind<EitherTKind.Witness<OptionalKind.Witness, TestError>, String>>
          funcReturnsRight = i -> rightT("Value:" + i);

      var result = eitherTMonad.flatMap(funcReturnsRight, initialRight);

      assertThatEitherT(result, EitherTMonadTest.this::unwrapOuterOptional)
          .isPresentRight()
          .hasRightValue("Value:10");
    }

    @Test
    @DisplayName("flatMap: Initial Right, Function returns Left")
    void flatMap_initialRight_funcReturnsLeft() {
      var initialRight = rightT(10);
      Function<Integer, Kind<EitherTKind.Witness<OptionalKind.Witness, TestError>, String>>
          funcReturnsLeft = i -> leftT("FuncError_" + i);

      var result = eitherTMonad.flatMap(funcReturnsLeft, initialRight);

      assertThatEitherT(result, EitherTMonadTest.this::unwrapOuterOptional)
          .isPresentLeft()
          .hasLeftValue(new TestError("FuncError_10"));
    }

    @Test
    @DisplayName("flatMap: Initial Right, Function returns Empty Outer Monad")
    void flatMap_initialRight_funcReturnsEmptyOuter() {
      var initialRight = rightT(20);
      Function<Integer, Kind<EitherTKind.Witness<OptionalKind.Witness, TestError>, String>>
          funcReturnsEmpty = _ -> emptyT();

      var result = eitherTMonad.flatMap(funcReturnsEmpty, initialRight);

      assertThatEitherT(result, EitherTMonadTest.this::unwrapOuterOptional).isEmpty();
    }

    @Test
    @DisplayName("flatMap: Initial Left, Function should not be called")
    void flatMap_initialLeft_funcNotCalled() {
      Kind<EitherTKind.Witness<OptionalKind.Witness, TestError>, Integer> initialLeft =
          leftT("InitialError");
      Function<Integer, Kind<EitherTKind.Witness<OptionalKind.Witness, TestError>, String>>
          funcShouldNotRun =
              _ -> {
                throw new AssertionError("Function should not have been called for Left input");
              };

      var result = eitherTMonad.flatMap(funcShouldNotRun, initialLeft);

      assertThatEitherT(result, EitherTMonadTest.this::unwrapOuterOptional)
          .isPresentLeft()
          .hasLeftValue(new TestError("InitialError"));
    }

    @Test
    @DisplayName("flatMap: Initial Empty Outer Monad, Function should not be called")
    void flatMap_initialEmptyOuter_funcNotCalled() {
      Kind<EitherTKind.Witness<OptionalKind.Witness, TestError>, Integer> initialEmptyOuter =
          emptyT();
      Function<Integer, Kind<EitherTKind.Witness<OptionalKind.Witness, TestError>, String>>
          funcShouldNotRun =
              _ -> {
                throw new AssertionError(
                    "Function should not have been called for empty outer input");
              };

      var result = eitherTMonad.flatMap(funcShouldNotRun, initialEmptyOuter);

      assertThatEitherT(result, EitherTMonadTest.this::unwrapOuterOptional).isEmpty();
    }

    @Test
    @DisplayName("flatMap: Function throws unhandled RuntimeException")
    void flatMap_functionThrowsRuntimeException() {
      var initialRight = rightT(30);
      RuntimeException runtimeEx = new RuntimeException("Error in function application!");
      Function<Integer, Kind<EitherTKind.Witness<OptionalKind.Witness, TestError>, String>>
          funcThrows =
              _ -> {
                throw runtimeEx;
              };

      assertThatThrownBy(() -> eitherTMonad.flatMap(funcThrows, initialRight))
          .isInstanceOf(RuntimeException.class)
          .isSameAs(runtimeEx);
    }
  }

  @Nested
  @DisplayName("MonadError Operations")
  class MonadErrorOperationTests {

    Kind<EitherTKind.Witness<OptionalKind.Witness, TestError>, Integer> rightVal;
    Kind<EitherTKind.Witness<OptionalKind.Witness, TestError>, Integer> leftVal;
    Kind<EitherTKind.Witness<OptionalKind.Witness, TestError>, Integer> emptyVal;
    TestError raisedErrorObj;
    Kind<EitherTKind.Witness<OptionalKind.Witness, TestError>, Integer> raisedErrorKind;

    @BeforeEach
    void setUpMonadError() {
      rightVal = rightT(100);
      leftVal = leftT("E404");
      emptyVal = emptyT();
      raisedErrorObj = new TestError("E500");
      raisedErrorKind = eitherTMonad.raiseError(raisedErrorObj);
    }

    @Test
    @DisplayName("raiseError should create Left in Optional")
    void raiseError_shouldCreateLeftInOptional() {
      assertThatEitherT(raisedErrorKind, EitherTMonadTest.this::unwrapOuterOptional)
          .isPresentLeft()
          .hasLeftValue(raisedErrorObj);
    }

    @Test
    @DisplayName("handleErrorWith should handle Left")
    void handleErrorWith_shouldHandleLeft() {
      Function<TestError, Kind<EitherTKind.Witness<OptionalKind.Witness, TestError>, Integer>>
          handler = err -> rightT(Integer.parseInt(err.code().substring(1)));

      var result = eitherTMonad.handleErrorWith(leftVal, handler);
      assertThatEitherT(result, EitherTMonadTest.this::unwrapOuterOptional)
          .isPresentRight()
          .hasRightValue(404);
    }

    @Test
    @DisplayName("handleErrorWith should ignore Right")
    void handleErrorWith_shouldIgnoreRight() {
      Function<TestError, Kind<EitherTKind.Witness<OptionalKind.Witness, TestError>, Integer>>
          handler = _ -> rightT(-1);

      var result = eitherTMonad.handleErrorWith(rightVal, handler);
      assertThatEitherT(result, EitherTMonadTest.this::unwrapOuterOptional)
          .isEqualToEitherT(rightVal);
    }

    @Test
    @DisplayName("handleErrorWith should propagate empty")
    void handleErrorWith_shouldPropagateEmpty() {
      Function<TestError, Kind<EitherTKind.Witness<OptionalKind.Witness, TestError>, Integer>>
          handler = _ -> rightT(-1);

      var result = eitherTMonad.handleErrorWith(emptyVal, handler);
      assertThatEitherT(result, EitherTMonadTest.this::unwrapOuterOptional).isEmpty();
    }

    @Test
    @DisplayName("recoverWith should replace Left with the fallback")
    void recoverWith_shouldReplaceLeftWithFallback() {
      var result = eitherTMonad.recoverWith(leftVal, rightT(-1));
      assertThatEitherT(result, EitherTMonadTest.this::unwrapOuterOptional)
          .isPresentRight()
          .hasRightValue(-1);
    }

    @Test
    @DisplayName("recoverWith should ignore Right")
    void recoverWith_shouldIgnoreRight() {
      var result = eitherTMonad.recoverWith(rightVal, rightT(-1));
      assertThatEitherT(result, EitherTMonadTest.this::unwrapOuterOptional)
          .isEqualToEitherT(rightVal);
    }

    @Test
    @DisplayName("recover should replace Left with the value")
    void recover_shouldReplaceLeftWithValue() {
      var result = eitherTMonad.recover(leftVal, -7);
      assertThatEitherT(result, EitherTMonadTest.this::unwrapOuterOptional)
          .isPresentRight()
          .hasRightValue(-7);
    }

    @Test
    @DisplayName("recover refuses a null value, whether or not the source is a Left")
    void recover_refusesNullValue() {
      assertThatNullPointerException()
          .isThrownBy(() -> eitherTMonad.recover(leftVal, null))
          .withMessage("EitherTMonad.recover value cannot be null");
      assertThatNullPointerException()
          .isThrownBy(() -> eitherTMonad.recover(rightVal, null))
          .withMessage("EitherTMonad.recover value cannot be null");
    }

    @Test
    @DisplayName("recoverWith rejects a null source eagerly")
    @SuppressWarnings("DataFlowIssue") // null source exercises recoverWith's guard
    void recoverWith_rejectsNullSource() {
      assertThatThrownBy(() -> eitherTMonad.recoverWith(null, rightT(-1)))
          .isInstanceOf(NullPointerException.class)
          .hasMessageContaining("recoverWith (source)");
    }

    @Test
    @DisplayName("recoverWith rejects a null fallback eagerly, even against a Right")
    @SuppressWarnings("DataFlowIssue") // null fallback exercises recoverWith's guard
    void recoverWith_rejectsNullFallbackAgainstRight() {
      assertThatThrownBy(() -> eitherTMonad.recoverWith(rightVal, null))
          .isInstanceOf(NullPointerException.class)
          .hasMessageContaining("recoverWith (fallback)");
    }

    @Test
    @DisplayName("recover rejects a null source, naming recover")
    @SuppressWarnings("DataFlowIssue") // null source exercises recover's guard
    void recover_rejectsNullSource() {
      assertThatThrownBy(() -> eitherTMonad.recover(null, 1))
          .isInstanceOf(NullPointerException.class)
          .hasMessageContaining("recover (source)");
    }
  }

  @Nested
  @DisplayName("Functor Laws")
  class FunctorLawTests {

    @ParameterizedTest(name = "identity holds on {0}")
    @MethodSource("org.higherkindedj.hkt.either_t.EitherTLawFixtures#kinds")
    void identity(
        String label, Kind<EitherTKind.Witness<OptionalKind.Witness, TestError>, Integer> fa) {
      FunctorLaws.assertIdentity(eitherTMonad, fa, equalityChecker);
    }

    @ParameterizedTest(name = "composition holds on {0}")
    @MethodSource("org.higherkindedj.hkt.either_t.EitherTLawFixtures#kinds")
    void composition(
        String label, Kind<EitherTKind.Witness<OptionalKind.Witness, TestError>, Integer> fa) {
      FunctorLaws.assertComposition(eitherTMonad, fa, validMapper, secondMapper, equalityChecker);
    }
  }

  @Nested
  @DisplayName("Applicative Laws")
  class ApplicativeLawTests {

    @ParameterizedTest(name = "identity holds on {0}")
    @MethodSource("org.higherkindedj.hkt.either_t.EitherTLawFixtures#kinds")
    void identity(
        String label, Kind<EitherTKind.Witness<OptionalKind.Witness, TestError>, Integer> v) {
      ApplicativeLaws.assertIdentity(eitherTMonad, v, equalityChecker);
    }

    @ParameterizedTest(name = "homomorphism holds on value {0}")
    @MethodSource("org.higherkindedj.hkt.either_t.EitherTLawFixtures#values")
    void homomorphism(Integer value) {
      ApplicativeLaws.assertHomomorphism(eitherTMonad, value, validMapper, equalityChecker);
    }

    @ParameterizedTest(name = "interchange holds on value {0}")
    @MethodSource("org.higherkindedj.hkt.either_t.EitherTLawFixtures#values")
    void interchange(Integer value) {
      ApplicativeLaws.assertInterchange(eitherTMonad, validFunctionKind, value, equalityChecker);
    }

    @ParameterizedTest(name = "composition holds on {0}")
    @MethodSource("org.higherkindedj.hkt.either_t.EitherTLawFixtures#kinds")
    void composition(
        String label, Kind<EitherTKind.Witness<OptionalKind.Witness, TestError>, Integer> w) {
      Kind<EitherTKind.Witness<OptionalKind.Witness, TestError>, Function<String, String>> u =
          rightT(secondMapper);
      ApplicativeLaws.assertComposition(eitherTMonad, u, validFunctionKind, w, equalityChecker);
    }
  }

  @Nested
  @DisplayName("Monad Laws")
  class MonadLawTests {

    @ParameterizedTest(name = "left identity holds on value {0}")
    @MethodSource("org.higherkindedj.hkt.either_t.EitherTLawFixtures#values")
    void leftIdentity(Integer value) {
      MonadLaws.assertLeftIdentity(eitherTMonad, value, testFunction, equalityChecker);
    }

    @ParameterizedTest(name = "right identity holds on {0}")
    @MethodSource("org.higherkindedj.hkt.either_t.EitherTLawFixtures#kinds")
    void rightIdentity(
        String label, Kind<EitherTKind.Witness<OptionalKind.Witness, TestError>, Integer> m) {
      MonadLaws.assertRightIdentity(eitherTMonad, m, equalityChecker);
    }

    @ParameterizedTest(name = "associativity holds on {0}")
    @MethodSource("org.higherkindedj.hkt.either_t.EitherTLawFixtures#kinds")
    void associativity(
        String label, Kind<EitherTKind.Witness<OptionalKind.Witness, TestError>, Integer> m) {
      MonadLaws.assertAssociativity(eitherTMonad, m, testFunction, chainFunction, equalityChecker);
    }
  }

  @Nested
  @DisplayName("Edge Cases")
  class EdgeCaseTests {

    @Test
    @DisplayName("of refuses a null value")
    void of_refusesNullValue() {
      assertThatNullPointerException()
          .isThrownBy(() -> eitherTMonad.of(null))
          .withMessage("EitherTMonad.of value cannot be null");
    }

    @Test
    @DisplayName("raiseError refuses a null error, since a Left always holds one")
    void raiseError_withNullError() {
      assertThatNullPointerException()
          .isThrownBy(() -> eitherTMonad.raiseError(null))
          .withMessage("EitherTMonad.raiseError error cannot be null");
    }
  }

  @Nested
  @DisplayName("Stack Safety")
  class StackSafetyTests {

    // Far deeper than the default thread stack holds when each step nests the previous run
    private static final int DEPTH = 100_000;

    @Test
    @DisplayName("a long chain of map calls over Lazy runs without overflowing the stack")
    void deepMapChainOverLazy() throws Throwable {
      Monad<LazyKind.Witness> lazyMonad = Instances.monad(lazy());
      MonadError<EitherTKind.Witness<LazyKind.Witness, TestError>, TestError> overLazy =
          Instances.eitherT(lazyMonad);
      Kind<EitherTKind.Witness<LazyKind.Witness, TestError>, Integer> chain =
          EITHER_T.widen(EitherT.right(lazyMonad, 0));
      for (int i = 0; i < DEPTH; i++) {
        chain = overLazy.map(n -> n + 1, chain);
      }

      assertThatLazy(EITHER_T.narrow(chain).value()).whenForcedHasValue(Either.right(DEPTH));
    }
  }
}
