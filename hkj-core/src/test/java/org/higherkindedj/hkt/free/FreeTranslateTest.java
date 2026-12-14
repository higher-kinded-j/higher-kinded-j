// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.free;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.higherkindedj.hkt.free.test.IdentityKindHelper.IDENTITY;
import static org.higherkindedj.hkt.instances.Witnesses.*;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.LongStream;
import org.higherkindedj.hkt.Kind;
import org.higherkindedj.hkt.Natural;
import org.higherkindedj.hkt.assertions.FreeAssert;
import org.higherkindedj.hkt.eitherf.EitherF;
import org.higherkindedj.hkt.eitherf.EitherFFunctor;
import org.higherkindedj.hkt.eitherf.EitherFKind;
import org.higherkindedj.hkt.eitherf.EitherFKindHelper;
import org.higherkindedj.hkt.eitherf.Interpreters;
import org.higherkindedj.hkt.free.test.Identity;
import org.higherkindedj.hkt.free.test.IdentityKind;
import org.higherkindedj.hkt.free.test.IdentityKindHelper;
import org.higherkindedj.hkt.free.test.IdentityMonad;
import org.higherkindedj.hkt.free_ap.FreeAp;
import org.higherkindedj.hkt.instances.Instances;
import org.higherkindedj.hkt.maybe.Maybe;
import org.higherkindedj.hkt.maybe.MaybeKind;
import org.higherkindedj.hkt.maybe.MaybeKindHelper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

@DisplayName("Free.translate Test Suite")
class FreeTranslateTest {

  private final IdentityMonad identityMonad = IdentityMonad.INSTANCE;

  @Nested
  @DisplayName("translate preserves structure")
  class TranslatePreservesStructure {

    @Test
    @DisplayName("translate Pure preserves value")
    void translatePurePreservesValue() {
      Free<IdentityKind.Witness, String> pure = Free.pure("hello");

      // Translate from Identity to EitherF<Identity, Maybe>
      Natural<IdentityKind.Witness, EitherFKind.Witness<IdentityKind.Witness, MaybeKind.Witness>>
          nat =
              new Natural<>() {
                @Override
                public <A>
                    Kind<EitherFKind.Witness<IdentityKind.Witness, MaybeKind.Witness>, A> apply(
                        Kind<IdentityKind.Witness, A> fa) {
                  return EitherFKindHelper.EITHERF.widen(EitherF.left(fa));
                }
              };

      EitherFFunctor<IdentityKind.Witness, MaybeKind.Witness> functor =
          EitherFFunctor.of(identityMonad, Instances.monadError(maybe()));

      Free<EitherFKind.Witness<IdentityKind.Witness, MaybeKind.Witness>, String> translated =
          Free.translate(pure, nat, functor);

      assertThat(translated).isInstanceOf(Free.Pure.class);
      assertThat(((Free.Pure<?, String>) translated).value()).isEqualTo("hello");
    }

    @Test
    @DisplayName("translate liftF preserves computation")
    @SuppressWarnings("migration-nudge") // exercises the Free/Inject primitives directly
    void translateLiftFPreservesComputation() {
      // Create a simple program: liftF an Identity instruction, then map
      Kind<IdentityKind.Witness, Integer> instruction = IDENTITY.widen(new Identity<>(42));
      Free<IdentityKind.Witness, Integer> program = Free.liftF(instruction, identityMonad);

      // Translate Identity -> EitherF<Identity, Maybe> via Left injection
      Natural<IdentityKind.Witness, EitherFKind.Witness<IdentityKind.Witness, MaybeKind.Witness>>
          nat =
              new Natural<>() {
                @Override
                public <A>
                    Kind<EitherFKind.Witness<IdentityKind.Witness, MaybeKind.Witness>, A> apply(
                        Kind<IdentityKind.Witness, A> fa) {
                  return EitherFKindHelper.EITHERF.widen(EitherF.left(fa));
                }
              };

      EitherFFunctor<IdentityKind.Witness, MaybeKind.Witness> functor =
          EitherFFunctor.of(identityMonad, Instances.monadError(maybe()));

      Free<EitherFKind.Witness<IdentityKind.Witness, MaybeKind.Witness>, Integer> translated =
          Free.translate(program, nat, functor);

      // Interpret the translated program
      Natural<IdentityKind.Witness, IdentityKind.Witness> identityInterp = Natural.identity();
      Natural<MaybeKind.Witness, IdentityKind.Witness> maybeInterp =
          new Natural<>() {
            @Override
            public <A> Kind<IdentityKind.Witness, A> apply(Kind<MaybeKind.Witness, A> fa) {
              Maybe<A> maybe = MaybeKindHelper.MAYBE.narrow(fa);
              return IdentityKindHelper.IDENTITY.widen(new Identity<>(maybe.get()));
            }
          };

      Natural<EitherFKind.Witness<IdentityKind.Witness, MaybeKind.Witness>, IdentityKind.Witness>
          combinedInterp = Interpreters.combine(identityInterp, maybeInterp);

      Kind<IdentityKind.Witness, Integer> result =
          translated.foldMap(combinedInterp, identityMonad);
      Identity<Integer> id = IDENTITY.narrow(result);
      assertThat(id.value()).isEqualTo(42);
    }

    @Test
    @DisplayName("translate preserves flatMap chains")
    @SuppressWarnings("migration-nudge") // exercises the Free/Inject primitives directly
    void translatePreservesFlatMapChains() {
      // Build a program with flatMap
      Kind<IdentityKind.Witness, Integer> instruction = IDENTITY.widen(new Identity<>(10));
      Free<IdentityKind.Witness, Integer> program =
          Free.liftF(instruction, identityMonad)
              .flatMap(x -> Free.pure(x * 2))
              .flatMap(x -> Free.pure(x + 1));

      // Translate and interpret
      Natural<IdentityKind.Witness, EitherFKind.Witness<IdentityKind.Witness, MaybeKind.Witness>>
          nat =
              new Natural<>() {
                @Override
                public <A>
                    Kind<EitherFKind.Witness<IdentityKind.Witness, MaybeKind.Witness>, A> apply(
                        Kind<IdentityKind.Witness, A> fa) {
                  return EitherFKindHelper.EITHERF.widen(EitherF.left(fa));
                }
              };

      EitherFFunctor<IdentityKind.Witness, MaybeKind.Witness> functor =
          EitherFFunctor.of(identityMonad, Instances.monadError(maybe()));

      Free<EitherFKind.Witness<IdentityKind.Witness, MaybeKind.Witness>, Integer> translated =
          Free.translate(program, nat, functor);

      Natural<IdentityKind.Witness, IdentityKind.Witness> identityInterp = Natural.identity();
      Natural<MaybeKind.Witness, IdentityKind.Witness> maybeInterp =
          new Natural<>() {
            @Override
            public <A> Kind<IdentityKind.Witness, A> apply(Kind<MaybeKind.Witness, A> fa) {
              Maybe<A> maybe = MaybeKindHelper.MAYBE.narrow(fa);
              return IdentityKindHelper.IDENTITY.widen(new Identity<>(maybe.get()));
            }
          };

      Natural<EitherFKind.Witness<IdentityKind.Witness, MaybeKind.Witness>, IdentityKind.Witness>
          combinedInterp = Interpreters.combine(identityInterp, maybeInterp);

      Kind<IdentityKind.Witness, Integer> result =
          translated.foldMap(combinedInterp, identityMonad);
      Identity<Integer> id = IDENTITY.narrow(result);
      assertThat(id.value()).isEqualTo(21); // 10 * 2 + 1
    }

    @Test
    @DisplayName("translate preserves HandleError structure")
    void translatePreservesHandleError() {
      Free<IdentityKind.Witness, String> program =
          Free.<IdentityKind.Witness, String>pure("test")
              .handleError(RuntimeException.class, _ -> Free.pure("recovered"));

      Free<IdentityKind.Witness, String> translated =
          Free.translate(program, Natural.identity(), identityMonad);

      FreeAssert.assertThatFree(translated).isHandleError();

      Kind<IdentityKind.Witness, String> result =
          translated.foldMap(Natural.identity(), identityMonad);
      assertThat(IDENTITY.narrow(result).value()).isEqualTo("test");
    }
  }

  @Nested
  @DisplayName("Stack Safety")
  class StackSafety {

    // Far deeper than the default thread stack holds when each step nests the previous run
    private static final int DEPTH = 100_000;

    @Test
    @DisplayName("translate handles deeply nested flatMap chains without stack overflow")
    void translateHandlesDeeplyNestedFlatMapChains() {
      // Build a left-associated flatMap chain deep enough to overflow without trampolining
      Free<IdentityKind.Witness, Integer> program = Free.pure(0);
      for (int i = 0; i < 10_000; i++) {
        program = program.flatMap(x -> Free.pure(x + 1));
      }

      Free<IdentityKind.Witness, Integer> translated =
          Free.translate(program, Natural.identity(), identityMonad);

      Kind<IdentityKind.Witness, Integer> result =
          translated.foldMap(Natural.identity(), identityMonad);
      Identity<Integer> id = IDENTITY.narrow(result);
      assertThat(id.value()).isEqualTo(10_000);
    }

    @Test
    @DisplayName("translate handles an Ap holding a long chain of map calls")
    void translateHandlesApWithLongMapChain() {
      FreeAp<IdentityKind.Witness, Integer> freeAp = FreeAp.lift(IDENTITY.widen(new Identity<>(0)));
      for (int i = 0; i < DEPTH; i++) {
        freeAp = freeAp.map(x -> x + 1);
      }

      Free<IdentityKind.Witness, Integer> translated =
          Free.translate(new Free.Ap<>(freeAp), Natural.identity(), identityMonad);

      Kind<IdentityKind.Witness, Integer> result =
          translated.foldMap(Natural.identity(), identityMonad);
      assertThat(IDENTITY.narrow(result).value()).isEqualTo(DEPTH);
    }

    @Test
    @DisplayName("translate meets the instructions of a long map2 fold in the order written")
    void translateLongMap2FoldInOrder() {
      List<Long> seen = new ArrayList<>();
      Natural<IdentityKind.Witness, IdentityKind.Witness> recording =
          new Natural<>() {
            @Override
            public <A> Kind<IdentityKind.Witness, A> apply(Kind<IdentityKind.Witness, A> fa) {
              seen.add((Long) IdentityKindHelper.IDENTITY.narrow(fa).value());
              return fa;
            }
          };
      FreeAp<IdentityKind.Witness, Long> sum = FreeAp.lift(IDENTITY.widen(new Identity<>(0L)));
      for (long i = 1; i < DEPTH; i++) {
        sum = sum.map2(FreeAp.lift(IDENTITY.widen(new Identity<>(i))), Long::sum);
      }

      Free<IdentityKind.Witness, Long> translated =
          Free.translate(new Free.Ap<>(sum), recording, identityMonad);

      assertThat(seen).isEqualTo(LongStream.range(0, DEPTH).boxed().toList());
      Kind<IdentityKind.Witness, Long> result =
          translated.foldMap(Natural.identity(), identityMonad);
      assertThat(IDENTITY.narrow(result).value()).isEqualTo((long) DEPTH * (DEPTH - 1) / 2);
    }

    @Test
    @DisplayName("translate handles a long chain of handleError calls")
    void translateHandlesLongHandleErrorChain() {
      Free<IdentityKind.Witness, Integer> program = Free.pure(0);
      for (int i = 0; i < DEPTH; i++) {
        program = program.handleError(RuntimeException.class, _ -> Free.pure(-1));
      }

      Free<IdentityKind.Witness, Integer> translated =
          Free.translate(program, Natural.identity(), identityMonad);

      Kind<IdentityKind.Witness, Integer> result =
          translated.foldMap(Natural.identity(), identityMonad);
      assertThat(IDENTITY.narrow(result).value()).isZero();
    }
  }

  @Nested
  @DisplayName("Null Validation")
  class NullValidation {

    @Test
    @DisplayName("translate rejects null program")
    @SuppressWarnings("DataFlowIssue") // null is passed deliberately to verify rejection
    void translateRejectsNullProgram() {
      assertThatThrownBy(() -> Free.translate(null, Natural.identity(), identityMonad))
          .isInstanceOf(NullPointerException.class);
    }

    @Test
    @DisplayName("translate rejects null natural transformation")
    @SuppressWarnings("DataFlowIssue") // null is passed deliberately to verify rejection
    void translateRejectsNullNat() {
      Free<IdentityKind.Witness, String> program = Free.pure("test");
      assertThatThrownBy(() -> Free.translate(program, null, identityMonad))
          .isInstanceOf(NullPointerException.class);
    }

    @Test
    @DisplayName("translate rejects null functor")
    @SuppressWarnings("DataFlowIssue") // null is passed deliberately to verify rejection
    void translateRejectsNullFunctor() {
      Free<IdentityKind.Witness, String> program = Free.pure("test");
      assertThatThrownBy(() -> Free.translate(program, Natural.identity(), null))
          .isInstanceOf(NullPointerException.class);
    }
  }
}
