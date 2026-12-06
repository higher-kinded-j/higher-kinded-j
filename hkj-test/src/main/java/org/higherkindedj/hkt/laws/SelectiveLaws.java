// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.laws;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.function.BiPredicate;
import java.util.function.Function;
import org.higherkindedj.hkt.Choice;
import org.higherkindedj.hkt.Kind;
import org.higherkindedj.hkt.Selective;
import org.higherkindedj.hkt.TypeArity;
import org.higherkindedj.hkt.Unit;
import org.higherkindedj.hkt.WitnessArity;

/**
 * Flat law-verification helpers for {@link Selective} instances.
 *
 * <p>Verifies the pure-input semantics laws that pin down {@code select}'s behaviour, and the
 * checks that {@code ifS} and {@code whenS} run only the branch their condition picks:
 *
 * <ul>
 *   <li><b>Left-pure</b>: {@code select(of(Left(a)), ff) ≡ ap(ff, of(a))} — a left choice forces
 *       the function to be applied
 *   <li><b>Right-pure</b>: {@code select(of(Right(b)), ff) ≡ of(b)} — a right choice short-circuits
 *       and ignores the function
 *   <li><b>IfS true</b>: {@code ifS(of(true), t, e) ≡ t} — the then branch, and not the else one
 *   <li><b>IfS false</b>: {@code ifS(of(false), t, e) ≡ e} — the else branch, and not the then one
 *   <li><b>WhenS false</b>: {@code whenS(of(false), x) ≡ of(Unit.INSTANCE)} — no effect at all
 * </ul>
 *
 * <p>The last three hold only for a {@code select} that skips the effect of a {@code Right}, as
 * every instance in this library does. A {@code select} built from {@code ap} runs every effect,
 * and {@link #assertRightPure} already assumes the same of it. Each of the checks compares results
 * alone, so pass a branch that fails or has an effect as the one not taken: two branches that both
 * succeed give the same answer whether or not both run.
 *
 * <p>The function argument {@code ff} is taken as a {@code Kind<F, Function<A, B>>} rather than a
 * bare {@code Function<A, B>} so the laws can be verified against effectful function values, not
 * just pure-lifted ones. Callers passing a pure function should wrap it via {@code sel.of(f)} at
 * the call site.
 *
 * <p>The full free-applicative-based selective laws (associativity, distributivity) are not checked
 * here — they require infrastructure for free functors that is out of scope.
 */
public final class SelectiveLaws {

  private SelectiveLaws() {}

  /** Left-pure: {@code select(of(Left(a)), ff) == ap(ff, of(a))}. */
  public static <F extends WitnessArity<TypeArity.Unary>, A, B> void assertLeftPure(
      Selective<F> sel,
      A leftValue,
      Kind<F, Function<A, B>> ff,
      BiPredicate<Kind<F, ?>, Kind<F, ?>> eq) {
    Kind<F, Choice<A, B>> ofLeft = sel.of(Selective.left(leftValue));
    Kind<F, B> lhs = sel.select(ofLeft, ff);
    Kind<F, B> rhs = sel.ap(ff, sel.of(leftValue));
    assertThat(eq.test(lhs, rhs))
        .as("Selective left-pure: select(of(Left(a)), ff) == ap(ff, of(a))")
        .isTrue();
  }

  /** Right-pure: {@code select(of(Right(b)), ff) == of(b)}. */
  public static <F extends WitnessArity<TypeArity.Unary>, A, B> void assertRightPure(
      Selective<F> sel,
      B rightValue,
      Kind<F, Function<A, B>> ff,
      BiPredicate<Kind<F, ?>, Kind<F, ?>> eq) {
    Kind<F, Choice<A, B>> ofRight = sel.of(Selective.right(rightValue));
    Kind<F, B> lhs = sel.select(ofRight, ff);
    Kind<F, B> rhs = sel.of(rightValue);
    assertThat(eq.test(lhs, rhs))
        .as("Selective right-pure: select(of(Right(b)), ff) == of(b)")
        .isTrue();
  }

  /**
   * IfS true: {@code ifS(of(true), t, e) == t}.
   *
   * <p>Holds only for a {@code select} that skips the effect of a {@code Right}. Pass a branch that
   * fails or has an effect as {@code e}: two branches that both succeed pass the check even when
   * both run.
   */
  public static <F extends WitnessArity<TypeArity.Unary>, A> void assertIfSTrue(
      Selective<F> sel,
      Kind<F, A> thenBranch,
      Kind<F, A> elseBranch,
      BiPredicate<Kind<F, ?>, Kind<F, ?>> eq) {
    Kind<F, A> lhs = sel.ifS(sel.of(true), thenBranch, elseBranch);
    assertThat(eq.test(lhs, thenBranch))
        .as("Selective ifS true: ifS(of(true), t, e) == t")
        .isTrue();
  }

  /**
   * IfS false: {@code ifS(of(false), t, e) == e}.
   *
   * <p>Holds only for a {@code select} that skips the effect of a {@code Right}. Pass a branch that
   * fails or has an effect as {@code t}: two branches that both succeed pass the check even when
   * both run.
   */
  public static <F extends WitnessArity<TypeArity.Unary>, A> void assertIfSFalse(
      Selective<F> sel,
      Kind<F, A> thenBranch,
      Kind<F, A> elseBranch,
      BiPredicate<Kind<F, ?>, Kind<F, ?>> eq) {
    Kind<F, A> lhs = sel.ifS(sel.of(false), thenBranch, elseBranch);
    assertThat(eq.test(lhs, elseBranch))
        .as("Selective ifS false: ifS(of(false), t, e) == e")
        .isTrue();
  }

  /**
   * WhenS false: {@code whenS(of(false), x) == of(Unit.INSTANCE)}.
   *
   * <p>Holds only for a {@code select} that skips the effect of a {@code Right}. Pass an effect
   * that fails or has one as {@code x}: an effect that succeeds passes the check even when it runs.
   */
  public static <F extends WitnessArity<TypeArity.Unary>> void assertWhenSFalse(
      Selective<F> sel, Kind<F, Unit> effect, BiPredicate<Kind<F, ?>, Kind<F, ?>> eq) {
    Kind<F, Unit> lhs = sel.whenS(sel.of(false), effect);
    assertThat(eq.test(lhs, sel.of(Unit.INSTANCE)))
        .as("Selective whenS false: whenS(of(false), x) == of(Unit.INSTANCE)")
        .isTrue();
  }
}
