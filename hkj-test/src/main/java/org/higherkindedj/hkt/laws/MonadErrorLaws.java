// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.hkt.laws;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.function.BiPredicate;
import java.util.function.Function;
import org.higherkindedj.hkt.Kind;
import org.higherkindedj.hkt.MonadError;
import org.higherkindedj.hkt.TypeArity;
import org.higherkindedj.hkt.WitnessArity;

/**
 * Checks the three laws that tie raising an error to handling it in a {@link MonadError}.
 *
 * <ul>
 *   <li>Recovery: {@code handleErrorWith(raiseError(e), f) == f(e)}
 *   <li>Success passthrough: {@code handleErrorWith(of(a), f) == of(a)}
 *   <li>Left zero: {@code flatMap(f, raiseError(e)) == raiseError(e)}
 * </ul>
 *
 * <p>Each helper checks one law for a single fixture. Use a parameterised test or a jqwik property
 * to check a range of values and errors. A {@code MonadError} is also a {@code Monad}, so check it
 * against {@link MonadLaws} as well.
 */
public final class MonadErrorLaws {

  private MonadErrorLaws() {}

  /**
   * Recovery: {@code handleErrorWith(raiseError(e), f) == f(e)}.
   *
   * <p>Pass a handler whose result depends on the error it receives, such as {@code
   * monadError::of}. A handler that always returns the same value will miss an instance that passes
   * it a different error from the one raised.
   */
  public static <F extends WitnessArity<TypeArity.Unary>, E, A> void assertRecovery(
      MonadError<F, E> monadError,
      E error,
      Function<E, Kind<F, A>> handler,
      BiPredicate<Kind<F, ?>, Kind<F, ?>> eq) {
    Kind<F, A> lhs = monadError.handleErrorWith(monadError.<A>raiseError(error), handler);
    Kind<F, A> rhs = handler.apply(error);
    assertThat(eq.test(lhs, rhs))
        .as("MonadError recovery: handleErrorWith(raiseError(e), f) == f(e)")
        .isTrue();
  }

  /** Success passthrough: {@code handleErrorWith(of(a), f) == of(a)}. */
  public static <F extends WitnessArity<TypeArity.Unary>, E, A> void assertSuccessPassthrough(
      MonadError<F, E> monadError,
      A value,
      Function<E, Kind<F, A>> handler,
      BiPredicate<Kind<F, ?>, Kind<F, ?>> eq) {
    Kind<F, A> lhs = monadError.handleErrorWith(monadError.of(value), handler);
    Kind<F, A> rhs = monadError.of(value);
    assertThat(eq.test(lhs, rhs))
        .as("MonadError success passthrough: handleErrorWith(of(a), f) == of(a)")
        .isTrue();
  }

  /** Left zero: {@code flatMap(f, raiseError(e)) == raiseError(e)}. */
  public static <F extends WitnessArity<TypeArity.Unary>, E, A, B> void assertLeftZero(
      MonadError<F, E> monadError,
      E error,
      Function<A, Kind<F, B>> f,
      BiPredicate<Kind<F, ?>, Kind<F, ?>> eq) {
    Kind<F, B> lhs = monadError.flatMap(f, monadError.<A>raiseError(error));
    Kind<F, B> rhs = monadError.raiseError(error);
    assertThat(eq.test(lhs, rhs))
        .as("MonadError left zero: flatMap(f, raiseError(e)) == raiseError(e)")
        .isTrue();
  }
}
