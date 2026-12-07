// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.state_op;

import static org.assertj.core.api.Assertions.assertThat;
import static org.higherkindedj.hkt.state_op.StateOpKindHelper.STATE_OP;
import static org.higherkindedj.hkt.state_op.StateOpLawFixtures.ALICE;
import static org.higherkindedj.hkt.state_op.StateOpLawFixtures.viewName;

import java.util.function.Function;
import org.higherkindedj.hkt.Kind;
import org.higherkindedj.hkt.laws.FunctorLaws;
import org.higherkindedj.hkt.state.StateTuple;
import org.higherkindedj.hkt.state_op.StateOpLawFixtures.Person;
import org.higherkindedj.hkt.test.contract.Category;
import org.higherkindedj.hkt.test.contract.TypeClassContract;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * Test suite for {@link StateOpFunctor} and the continuation each {@link StateOp} carries.
 *
 * <p>The laws are driven by the shipped {@link FunctorLaws} over one operation of each kind in
 * {@link StateOpLawFixtures}.
 */
@DisplayName("StateOpFunctor Tests")
class StateOpFunctorTest {

  private static final StateOpFunctor<Person> FUNCTOR = StateOpFunctor.instance();

  @Nested
  @DisplayName("Functor Laws")
  class FunctorLawTests {
    final Function<Object, String> f = Object::toString;
    final Function<String, String> g = s -> s + "!";

    @ParameterizedTest(name = "identity holds on {0}")
    @MethodSource("org.higherkindedj.hkt.state_op.StateOpLawFixtures#kinds")
    void identity(String label, Kind<StateOpKind.Witness<Person>, Object> fa) {
      FunctorLaws.assertIdentity(FUNCTOR, fa, StateOpLawFixtures.EQ);
    }

    @ParameterizedTest(name = "composition holds on {0}")
    @MethodSource("org.higherkindedj.hkt.state_op.StateOpLawFixtures#kinds")
    void composition(String label, Kind<StateOpKind.Witness<Person>, Object> fa) {
      FunctorLaws.assertComposition(FUNCTOR, fa, f, g, StateOpLawFixtures.EQ);
    }
  }

  /**
   * {@code map} only composes onto the continuation, so a throwing function does not surface until
   * the operation runs, and {@link Category#EXCEPTIONS} is left out. The Functor laws are verified
   * in the {@code FunctorLawTests} block above.
   */
  @Test
  @DisplayName("Functor contract: operations and validations")
  void functorContract() {
    TypeClassContract.<StateOpKind.Witness<Person>>functor(StateOpFunctor.class)
        .<String>instance(FUNCTOR)
        .<Integer>withKind(viewName())
        .withMapper(String::length)
        .verifyOnly(Category.OPERATIONS, Category.VALIDATIONS);
  }

  @Nested
  @DisplayName("Continuation")
  class ContinuationTests {

    @Test
    @DisplayName("map applies the function to what the operation produces")
    void mapAppliesTheFunction() {
      Kind<StateOpKind.Witness<Person>, Integer> mapped = FUNCTOR.map(String::length, viewName());

      StateTuple<Person, Integer> result = STATE_OP.narrow(mapped).interpretState(ALICE);

      assertThat(result.value()).isEqualTo(5);
      assertThat(result.state()).isEqualTo(ALICE);
    }
  }
}
