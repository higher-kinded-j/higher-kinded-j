// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.either;

import static org.assertj.core.api.Assertions.assertThatNullPointerException;
import static org.higherkindedj.hkt.assertions.EitherAssert.assertThatEither;
import static org.higherkindedj.hkt.either.EitherKindHelper.EITHER;
import static org.higherkindedj.hkt.instances.Witnesses.either;

import java.util.Locale;
import java.util.function.Function;
import org.higherkindedj.hkt.Applicative;
import org.higherkindedj.hkt.Kind;
import org.higherkindedj.hkt.function.Function3;
import org.higherkindedj.hkt.function.Function4;
import org.higherkindedj.hkt.instances.Instances;
import org.higherkindedj.hkt.laws.ApplicativeLaws;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

@DisplayName("EitherApplicative")
class EitherApplicativeTest extends EitherTestBase {

  private Applicative<EitherKind.Witness<String>> applicative;

  @BeforeEach
  void setUpApplicative() {
    applicative = Instances.monadError(either());
    validateApplicativeFixtures();
  }

  // No separate Applicative contract smoke: this instance is the Either MonadError, so its
  // map/ap/map2 null-argument validation and exception propagation are already covered by the
  // contract in EitherMonadTest. A dedicated Applicative contract would only duplicate it.

  @Nested
  @DisplayName("Laws")
  class Laws {

    @ParameterizedTest(name = "identity holds on {0}")
    @MethodSource("org.higherkindedj.hkt.either.EitherLawFixtures#kinds")
    void identity(String label, Kind<EitherKind.Witness<String>, Integer> v) {
      ApplicativeLaws.assertIdentity(applicative, v, equalityChecker);
    }

    @ParameterizedTest(name = "homomorphism holds on value {0}")
    @MethodSource("org.higherkindedj.hkt.either.EitherLawFixtures#values")
    void homomorphism(Integer value) {
      ApplicativeLaws.assertHomomorphism(applicative, value, validMapper, equalityChecker);
    }

    @ParameterizedTest(name = "interchange holds on value {0}")
    @MethodSource("org.higherkindedj.hkt.either.EitherLawFixtures#values")
    void interchange(Integer value) {
      ApplicativeLaws.assertInterchange(applicative, validFunctionKind, value, equalityChecker);
    }

    @ParameterizedTest(name = "composition holds on {0}")
    @MethodSource("org.higherkindedj.hkt.either.EitherLawFixtures#kinds")
    void composition(String label, Kind<EitherKind.Witness<String>, Integer> w) {
      Kind<EitherKind.Witness<String>, Function<String, String>> u =
          EITHER.widen(Either.right(s -> "u(" + s + ")"));
      Kind<EitherKind.Witness<String>, Function<Integer, String>> v =
          EITHER.widen(Either.right(i -> "v" + i));
      ApplicativeLaws.assertComposition(applicative, u, v, w, equalityChecker);
    }

    @ParameterizedTest(name = "lazy map2 holds on {0}")
    @MethodSource("org.higherkindedj.hkt.either.EitherLawFixtures#kinds")
    void lazyMap2(String label, Kind<EitherKind.Witness<String>, Integer> fa) {
      EitherLawFixtures.kinds()
          .forEach(
              fixture -> {
                @SuppressWarnings("unchecked") // every fixture is a kind of this type
                Kind<EitherKind.Witness<String>, Integer> fb =
                    (Kind<EitherKind.Witness<String>, Integer>) fixture.get()[1];
                ApplicativeLaws.assertLazyMap2(
                    applicative, fa, fb, (a, b) -> a + "," + b, equalityChecker);
              });
    }
  }

  @Nested
  @DisplayName("Operation Tests")
  class OperationTests {

    @Test
    @DisplayName("ap() applies function to value - both Right")
    void apAppliesFunctionToValue() {
      Kind<EitherKind.Witness<String>, Function<Integer, String>> funcKind =
          applicative.of(i -> "value:" + i);
      Kind<EitherKind.Witness<String>, Integer> valueKind = applicative.of(DEFAULT_RIGHT_VALUE);

      var result = applicative.ap(funcKind, valueKind);

      assertThatEither(result).isRight().hasRight("value:42");
    }

    @Test
    @DisplayName("ap() propagates Left from function")
    void apPropagatesLeftFromFunction() {
      Kind<EitherKind.Witness<String>, Function<Integer, String>> funcKind =
          leftKind(TestErrorType.FUNCTION_ERROR);
      Kind<EitherKind.Witness<String>, Integer> valueKind = applicative.of(DEFAULT_RIGHT_VALUE);

      var result = applicative.ap(funcKind, valueKind);

      assertThatEither(result).isLeft().hasLeft(TestErrorType.FUNCTION_ERROR.message());
    }

    @Test
    @DisplayName("map2() combines two Right values")
    void map2CombinesTwoRightValues() {
      var r1 = applicative.of(10);
      var r2 = applicative.of("test");

      var result = applicative.map2(r1, r2, (i, s) -> s + ":" + i);

      assertThatEither(result).isRight().hasRight("test:10");
    }

    @Test
    @DisplayName("map3() combines three Right values")
    void map3CombinesThreeRightValues() {
      var r1 = applicative.of(1);
      var r2 = applicative.of("test");
      var r3 = applicative.of(3.14);

      Function3<Integer, String, Double, String> combiner =
          (i, s, d) -> String.format(Locale.ROOT, "%s:%d:%.2f", s, i, d);

      var result = applicative.map3(r1, r2, r3, combiner);

      assertThatEither(result).isRight().hasRight("test:1:3.14");
    }

    @Test
    @DisplayName("map4() combines four Right values")
    void map4CombinesFourRightValues() {
      var r1 = applicative.of(1);
      var r2 = applicative.of("test");
      var r3 = applicative.of(3.14);
      var r4 = applicative.of(true);

      Function4<Integer, String, Double, Boolean, String> combiner =
          (i, s, d, b) -> String.format(Locale.ROOT, "%s:%d:%.2f:%b", s, i, d, b);

      var result = applicative.map4(r1, r2, r3, r4, combiner);

      assertThatEither(result).isRight().hasRight("test:1:3.14:true");
    }
  }

  @Nested
  @DisplayName("Edge Cases Tests")
  class EdgeCasesTests {

    @Test
    @DisplayName("of() and a combiner that returns null are refused")
    void ofAndNullCombinerAreRefused() {
      Kind<EitherKind.Witness<String>, String> rightValue = applicative.of("test");

      assertThatNullPointerException()
          .isThrownBy(() -> applicative.of(null))
          .withMessage("EitherMonad.of value cannot be null");
      assertThatNullPointerException()
          .isThrownBy(() -> applicative.map2(rightValue, rightValue, (a, b) -> null))
          .withMessage("mapper must not return null");
    }

    @Test
    @DisplayName("mapN operations short-circuit on first Left")
    void mapNShortCircuitsOnFirstLeft() {
      Kind<EitherKind.Witness<String>, Integer> l1 = leftKind(TestErrorType.ERROR_1);
      Kind<EitherKind.Witness<String>, String> l2 = leftKind(TestErrorType.ERROR_2);
      Kind<EitherKind.Witness<String>, Double> l3 = leftKind(TestErrorType.ERROR_3);

      // All three are Left, so map3 short-circuits and never invokes the combiner.
      Function3<Integer, String, Double, String> combiner = (_, _, _) -> "result";

      Kind<EitherKind.Witness<String>, String> result = applicative.map3(l1, l2, l3, combiner);
      assertThatEither(result).isLeft().hasLeft(TestErrorType.ERROR_1.message());
    }

    @Test
    @DisplayName("Complex nested applicative operations")
    void complexNestedApplicativeOperations() {
      Kind<EitherKind.Witness<String>, Function<Integer, Function<String, String>>> nestedFunc =
          applicative.of(i -> s -> s + ":" + i);
      Kind<EitherKind.Witness<String>, Integer> intKind = applicative.of(DEFAULT_RIGHT_VALUE);
      Kind<EitherKind.Witness<String>, String> stringKind = applicative.of("test");

      var partialFunc = applicative.ap(nestedFunc, intKind);
      var result = applicative.ap(partialFunc, stringKind);

      assertThatEither(result).isRight().hasRight("test:42");
    }
  }
}
