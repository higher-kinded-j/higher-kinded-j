// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.free;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;
import static org.higherkindedj.hkt.assertions.EitherAssert.assertThatEither;
import static org.higherkindedj.hkt.free.test.IdentityKindHelper.IDENTITY;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import org.higherkindedj.hkt.Kind;
import org.higherkindedj.hkt.Natural;
import org.higherkindedj.hkt.either.Either;
import org.higherkindedj.hkt.free.test.Identity;
import org.higherkindedj.hkt.free.test.IdentityKind;
import org.higherkindedj.hkt.free.test.IdentityMonad;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Steps of a {@code Free} program that give an {@code Either}, chained and mapped. */
@DisplayName("Free: steps that give an Either")
class FreeEitherTest {

  private static final int DEPTH = 10_000;

  /** What a program gave, and how many instructions the interpreter ran for it. */
  private record Run<A>(A result, int instructions) {}

  private static <A> Run<A> run(Free<IdentityKind.Witness, A> program) {
    AtomicInteger instructions = new AtomicInteger();
    Natural<IdentityKind.Witness, IdentityKind.Witness> counting =
        new Natural<>() {
          @Override
          public <X> Kind<IdentityKind.Witness, X> apply(Kind<IdentityKind.Witness, X> fa) {
            instructions.incrementAndGet();
            return fa;
          }
        };
    A result = IDENTITY.narrow(program.foldMap(counting, IdentityMonad.INSTANCE)).value();
    return new Run<>(result, instructions.get());
  }

  /** A program of one instruction, which gives {@code result}. */
  @SuppressWarnings("migration-nudge") // exercises the Free primitives directly
  private static <A> Free<IdentityKind.Witness, Either<String, A>> step(Either<String, A> result) {
    return Free.liftF(IDENTITY.widen(new Identity<>(result)), IdentityMonad.INSTANCE);
  }

  /** One instruction, which fails for a value over 100. */
  private static Free<IdentityKind.Witness, Either<String, Integer>> addTen(Integer value) {
    return step(value > 100 ? Either.left("too big: " + value) : Either.right(value + 10));
  }

  /** One instruction, which fails for an odd value. */
  private static Free<IdentityKind.Witness, Either<String, String>> half(Integer value) {
    return step(value % 2 == 0 ? Either.right("half: " + value / 2) : Either.left("odd: " + value));
  }

  @Nested
  @DisplayName("bindEither")
  class BindEither {

    @Test
    @DisplayName("gives a Right to the next step")
    void rightReachesTheNextStep() {
      Run<Either<String, String>> run =
          run(Free.bindEither(step(Either.right(4)), FreeEitherTest::half));

      assertThatEither(run.result()).hasRight("half: 2");
      assertThat(run.instructions()).isEqualTo(2);
    }

    @Test
    @DisplayName("runs no instruction after a Left")
    void leftSkipsEveryLaterStep() {
      Free<IdentityKind.Witness, Either<String, Integer>> failed =
          Free.bindEither(step(Either.right(101)), FreeEitherTest::addTen);

      Run<Either<String, String>> run =
          run(
              Free.bindEither(
                  Free.bindEither(failed, FreeEitherTest::addTen), FreeEitherTest::half));

      assertThatEither(run.result()).hasLeft("too big: 101");
      assertThat(run.instructions()).isEqualTo(2);
    }

    @ParameterizedTest(name = "from {0}")
    @ValueSource(ints = {4, 101})
    @DisplayName("left identity: binding a pure Right is the step itself")
    void leftIdentity(int value) {
      assertThat(run(Free.bindEither(Free.pure(Either.right(value)), FreeEitherTest::addTen)))
          .isEqualTo(run(addTen(value)));
    }

    @ParameterizedTest(name = "from {0}")
    @ValueSource(ints = {4, 101})
    @DisplayName("right identity: binding to a pure Right changes nothing")
    void rightIdentity(int value) {
      assertThat(run(Free.bindEither(addTen(value), a -> Free.pure(Either.right(a)))))
          .isEqualTo(run(addTen(value)));
    }

    @ParameterizedTest(name = "from {0}")
    @ValueSource(ints = {4, 5, 101})
    @DisplayName("associativity: how the steps are nested does not matter")
    void associativity(int value) {
      Free<IdentityKind.Witness, Either<String, Integer>> first = step(Either.right(value));

      assertThat(
              run(
                  Free.bindEither(
                      Free.bindEither(first, FreeEitherTest::addTen), FreeEitherTest::half)))
          .isEqualTo(
              run(Free.bindEither(first, a -> Free.bindEither(addTen(a), FreeEitherTest::half))));
    }

    @Test
    @DisplayName("runs a long chain without overflowing the stack")
    void longChain() {
      Free<IdentityKind.Witness, Either<String, Integer>> program = Free.pure(Either.right(0));
      for (int i = 0; i < DEPTH; i++) {
        program = Free.bindEither(program, a -> Free.pure(Either.right(a + 1)));
      }

      assertThatEither(run(program).result()).hasRight(DEPTH);
    }

    @Test
    @DisplayName("refuses a null program or step")
    @SuppressWarnings("DataFlowIssue") // null is passed deliberately to verify rejection
    void refusesNull() {
      assertThatNullPointerException()
          .isThrownBy(() -> Free.bindEither(null, FreeEitherTest::half))
          .withMessage("program for bindEither cannot be null");
      assertThatNullPointerException()
          .isThrownBy(() -> Free.bindEither(step(Either.right(4)), null))
          .withMessage("next for bindEither cannot be null");
    }
  }

  @Nested
  @DisplayName("mapRight")
  class MapRight {

    private static final Function<Integer, String> LABEL = value -> "value: " + value;

    @Test
    @DisplayName("maps a Right")
    void mapsRight() {
      assertThatEither(run(Free.mapRight(addTen(4), LABEL)).result()).hasRight("value: 14");
    }

    @Test
    @DisplayName("leaves a Left without calling the function")
    void leavesLeft() {
      AtomicInteger calls = new AtomicInteger();

      Run<Either<String, Integer>> run =
          run(Free.mapRight(addTen(101), _ -> calls.incrementAndGet()));

      assertThatEither(run.result()).hasLeft("too big: 101");
      assertThat(calls).hasValue(0);
    }

    @ParameterizedTest(name = "from {0}")
    @ValueSource(ints = {4, 101})
    @DisplayName("agrees with bindEither to a pure Right")
    void agreesWithBindEither(int value) {
      assertThat(run(Free.mapRight(addTen(value), LABEL)))
          .isEqualTo(
              run(Free.bindEither(addTen(value), a -> Free.pure(Either.right(LABEL.apply(a))))));
    }

    @Test
    @DisplayName("refuses a null program or function")
    @SuppressWarnings("DataFlowIssue") // null is passed deliberately to verify rejection
    void refusesNull() {
      assertThatNullPointerException()
          .isThrownBy(() -> Free.mapRight(null, LABEL))
          .withMessage("program for mapRight cannot be null");
      assertThatNullPointerException()
          .isThrownBy(() -> Free.mapRight(addTen(4), null))
          .withMessage("f for mapRight cannot be null");
    }
  }
}
