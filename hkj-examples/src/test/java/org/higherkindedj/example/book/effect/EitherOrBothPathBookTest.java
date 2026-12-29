// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.example.book.effect;

import static org.assertj.core.api.Assertions.assertThat;
import static org.higherkindedj.example.book.effect.EitherOrBothPathBook.line;
import static org.higherkindedj.example.book.effect.EitherOrBothPathBook.stocked;

import java.util.concurrent.atomic.AtomicInteger;
import org.higherkindedj.example.book.optics.cast.LineItem;
import org.higherkindedj.hkt.effect.EitherOrBothPath;
import org.higherkindedj.hkt.effect.Path;
import org.higherkindedj.hkt.eitherorboth.EitherOrBoth;
import org.higherkindedj.hkt.nonemptylist.NonEmptyList;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Holds the claims the EitherOrBothPath page makes about a success that carries warnings. */
@DisplayName("EitherOrBothPath: a value, a refusal, or a value with warnings")
class EitherOrBothPathBookTest {

  @Test
  @DisplayName("a swapped item is a success that carries its warning")
  void keepsTheValueAndTheWarning() {
    EitherOrBothPath<NonEmptyList<String>, LineItem> lamp = stocked(line("LAMP"));

    assertThat(lamp.run().isBoth()).isTrue();
    assertThat(lamp.map(LineItem::sku).getOrElse("none")).isEqualTo("LAMP-2");
    assertThat(lamp.warnings().isJust()).isTrue();
  }

  @Test
  @DisplayName("via carries a warning forward, and a Left skips the step after it")
  void carriesWarningsForwardAndStopsAtALeft() {
    AtomicInteger calls = new AtomicInteger();

    // ANCHOR: via_stops
    EitherOrBothPath<NonEmptyList<String>, String> swapped =
        stocked(line("LAMP")).via(sent -> Path.bothNel("posted separately", sent.sku()));
    EitherOrBothPath<NonEmptyList<String>, String> refused =
        stocked(line("SOFA"))
            .via(
                sent -> {
                  calls.incrementAndGet();
                  return Path.rightNel(sent.sku());
                });

    assertThat(swapped.run())
        .isEqualTo(
            EitherOrBoth.both(
                NonEmptyList.of(
                    "LAMP is discontinued: LAMP-2 sent in its place", "posted separately"),
                "LAMP-2"));
    assertThat(refused.run().isLeft()).isTrue();
    assertThat(calls).hasValue(0); // the step after the Left did not run
    // ANCHOR_END: via_stops
  }

  @Test
  @DisplayName("zipWithAccum keeps the warnings of both sides, even when one is a Left")
  void accumulatesAcrossALeft() {
    // ANCHOR: accum_across_left
    EitherOrBoth<NonEmptyList<String>, String> both =
        stocked(line("LAMP"))
            .zipWithAccum(stocked(line("SOFA")), (first, second) -> first.sku() + second.sku())
            .run();

    assertThat(both)
        .isEqualTo(
            EitherOrBoth.left(
                NonEmptyList.of(
                    "LAMP is discontinued: LAMP-2 sent in its place", "no item called SOFA")));
    // ANCHOR_END: accum_across_left
  }
}
