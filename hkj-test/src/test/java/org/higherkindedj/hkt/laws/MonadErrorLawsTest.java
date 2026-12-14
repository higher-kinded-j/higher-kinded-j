// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.laws;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.higherkindedj.hkt.either.EitherKindHelper.EITHER;

import java.util.function.BiPredicate;
import java.util.function.Function;
import org.higherkindedj.hkt.Kind;
import org.higherkindedj.hkt.MonadError;
import org.higherkindedj.hkt.assertions.KindEquivalence;
import org.higherkindedj.hkt.either.Either;
import org.higherkindedj.hkt.either.EitherKind;
import org.higherkindedj.hkt.either.EitherMonad;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Checks that each {@link MonadErrorLaws} helper accepts a lawful instance and detects a violation.
 */
@DisplayName("MonadErrorLaws")
class MonadErrorLawsTest {

  private final MonadError<EitherKind.Witness<String>, String> good = EitherMonad.instance();
  private final MonadError<EitherKind.Witness<String>, String> broken = BrokenMonadError.INSTANCE;
  private final BiPredicate<
          Kind<EitherKind.Witness<String>, ?>, Kind<EitherKind.Witness<String>, ?>>
      eq = KindEquivalence.byEqualsAfter(EITHER::narrow);
  private final Function<Integer, Kind<EitherKind.Witness<String>, String>> f =
      i -> good.of("v" + i);

  @Test
  @DisplayName("assertRecovery passes for a lawful MonadError")
  void recoveryPasses() {
    MonadErrorLaws.assertRecovery(good, "order not found", good::of, eq);
  }

  @Test
  @DisplayName("assertSuccessPassthrough passes for a lawful MonadError")
  void successPassthroughPasses() {
    MonadErrorLaws.assertSuccessPassthrough(good, "kept", good::of, eq);
  }

  @Test
  @DisplayName("assertLeftZero passes for a lawful MonadError")
  void leftZeroPasses() {
    MonadErrorLaws.assertLeftZero(good, "order not found", f, eq);
  }

  @Test
  @DisplayName("assertRecovery fails when the handler is given another error")
  void recoveryFails() {
    assertThatThrownBy(
            () -> MonadErrorLaws.assertRecovery(broken, "order not found", broken::of, eq))
        .isInstanceOf(AssertionError.class)
        .hasMessageContaining("MonadError recovery");
  }

  @Test
  @DisplayName("assertSuccessPassthrough fails when a success is handled")
  void successPassthroughFails() {
    assertThatThrownBy(
            () -> MonadErrorLaws.assertSuccessPassthrough(broken, "kept", broken::of, eq))
        .isInstanceOf(AssertionError.class)
        .hasMessageContaining("MonadError success passthrough");
  }

  @Test
  @DisplayName("assertLeftZero fails when an error changes on its way through a step")
  void leftZeroFails() {
    assertThatThrownBy(() -> MonadErrorLaws.assertLeftZero(broken, "order not found", f, eq))
        .isInstanceOf(AssertionError.class)
        .hasMessageContaining("MonadError left zero");
  }

  /**
   * Always calls the handler with a different error, even on success. Its {@code flatMap} also
   * changes any error it passes on. The other operations delegate to {@link EitherMonad}.
   */
  private enum BrokenMonadError implements MonadError<EitherKind.Witness<String>, String> {
    INSTANCE;

    private static final EitherMonad<String> LAWFUL = EitherMonad.instance();

    @Override
    public <A> Kind<EitherKind.Witness<String>, A> of(A value) {
      return LAWFUL.of(value);
    }

    @Override
    public <A, B> Kind<EitherKind.Witness<String>, B> map(
        Function<? super A, ? extends B> fn, Kind<EitherKind.Witness<String>, A> input) {
      return LAWFUL.map(fn, input);
    }

    @Override
    public <A, B> Kind<EitherKind.Witness<String>, B> ap(
        Kind<EitherKind.Witness<String>, ? extends Function<A, B>> ff,
        Kind<EitherKind.Witness<String>, A> fa) {
      return LAWFUL.ap(ff, fa);
    }

    @Override
    public <A, B> Kind<EitherKind.Witness<String>, B> flatMap(
        Function<? super A, ? extends Kind<EitherKind.Witness<String>, B>> fn,
        Kind<EitherKind.Witness<String>, A> ma) {
      Either<String, A> either = EITHER.narrow(ma);
      if (either.isLeft()) {
        return EITHER.widen(Either.left(either.getLeft() + ", passed on"));
      }
      return LAWFUL.flatMap(fn, ma);
    }

    @Override
    public <A> Kind<EitherKind.Witness<String>, A> raiseError(String error) {
      return LAWFUL.raiseError(error);
    }

    @Override
    public <A> Kind<EitherKind.Witness<String>, A> handleErrorWith(
        Kind<EitherKind.Witness<String>, A> ma,
        Function<? super String, ? extends Kind<EitherKind.Witness<String>, A>> handler) {
      return handler.apply("not the error raised");
    }
  }
}
