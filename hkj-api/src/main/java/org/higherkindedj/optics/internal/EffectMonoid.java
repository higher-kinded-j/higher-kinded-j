// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.optics.internal;

import java.util.ArrayList;
import java.util.List;
import org.higherkindedj.hkt.Applicative;
import org.higherkindedj.hkt.Kind;
import org.higherkindedj.hkt.Monoid;
import org.higherkindedj.hkt.TypeArity;
import org.higherkindedj.hkt.Unit;
import org.higherkindedj.hkt.WitnessArity;

/**
 * Joins effects in order and keeps none of their results, for the optics that only read.
 *
 * <p>The results are {@link Unit} rather than null, since an applicative may read {@code of(null)}
 * as an empty or failed effect, as {@code Optional}'s does.
 *
 * @param app the applicative that combines the effects
 * @param <F> the effects' witness type
 */
public record EffectMonoid<F extends WitnessArity<TypeArity.Unary>>(Applicative<F> app)
    implements Monoid<Kind<F, Unit>> {

  private static final int RUN = 32;

  @Override
  public Kind<F, Unit> empty() {
    return app.of(Unit.INSTANCE);
  }

  @Override
  public Kind<F, Unit> combine(Kind<F, Unit> first, Kind<F, Unit> second) {
    return app.map2(first, second, (a, b) -> Unit.INSTANCE);
  }

  /**
   * Joins the effects in runs, then joins the runs pairwise.
   *
   * <p>Joined one at a time, an applicative that accumulates, such as {@code Validated} with a
   * concatenating semigroup, would copy everything gathered so far at every effect. Here each value
   * is copied within its run, and then once per level of pairs. The runs keep a short fold as cheap
   * as a plain loop.
   */
  @Override
  public Kind<F, Unit> combineAll(Iterable<Kind<F, Unit>> effects) {
    List<Kind<F, Unit>> runs = new ArrayList<>();
    Kind<F, Unit> run = empty();
    int length = 0;
    for (Kind<F, Unit> effect : effects) {
      if (length == RUN) {
        runs.add(run);
        run = empty();
        length = 0;
      }
      run = combine(run, effect);
      length++;
    }
    if (runs.isEmpty()) {
      return run;
    }
    runs.add(run);
    return joinPairwise(runs);
  }

  private Kind<F, Unit> joinPairwise(List<Kind<F, Unit>> effects) {
    List<Kind<F, Unit>> level = effects;
    while (level.size() > 1) {
      List<Kind<F, Unit>> next = new ArrayList<>((level.size() + 1) / 2);
      for (int i = 0; i + 1 < level.size(); i += 2) {
        next.add(combine(level.get(i), level.get(i + 1)));
      }
      if (level.size() % 2 == 1) {
        next.add(level.getLast());
      }
      level = next;
    }
    return level.getFirst();
  }
}
