// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.example.book.effect.maybe;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.higherkindedj.example.book.effect.maybe.MaybePathBook.PLACED;
import static org.higherkindedj.example.book.effect.maybe.MaybePathBook.UNKNOWN;
import static org.higherkindedj.example.book.effect.maybe.MaybePathBook.describe;
import static org.higherkindedj.example.book.effect.maybe.MaybePathBook.orders;
import static org.higherkindedj.example.book.effect.maybe.MaybePathBook.quantityOn;

import java.util.concurrent.atomic.AtomicInteger;
import org.higherkindedj.example.book.optics.cast.Order;
import org.higherkindedj.hkt.effect.MaybePath;
import org.higherkindedj.hkt.effect.Path;
import org.higherkindedj.hkt.maybe.Maybe;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Holds the claims the MaybePath page makes about a question that may have no answer. */
@DisplayName("MaybePath: a value or nothing, and when its steps run")
class MaybePathBookTest {

  @Test
  @DisplayName("an item on the order gives its quantity")
  void givesTheQuantityOfALineOnTheOrder() {
    assertThat(quantityOn(orders(), PLACED, "LAMP").run()).isEqualTo(Maybe.just(2));
  }

  @Test
  @DisplayName("no such line and no such order both give Nothing")
  void givesNothingForAMissingLineOrAMissingOrder() {
    assertThat(quantityOn(orders(), PLACED, "CHAIR").run()).isEqualTo(Maybe.nothing());
    assertThat(quantityOn(orders(), UNKNOWN, "LAMP").run()).isEqualTo(Maybe.nothing());
  }

  @Test
  @DisplayName("a step after Nothing does not run")
  void skipsTheStepsAfterNothing() {
    AtomicInteger calls = new AtomicInteger();

    // ANCHOR: skipped
    MaybePath<Order> missing = Path.maybe(orders().findById(UNKNOWN));

    MaybePath<String> name =
        missing.map(
            order -> {
              calls.incrementAndGet();
              return order.customer().name();
            });

    assertThat(name.run()).isEqualTo(Maybe.nothing());
    assertThat(calls).hasValue(0);
    // ANCHOR_END: skipped
  }

  @Test
  @DisplayName("a MaybePath is eager: its steps have run before run() is called")
  void runsItsStepsAsTheChainIsBuilt() {
    AtomicInteger calls = new AtomicInteger();

    // ANCHOR: eager
    MaybePath<Integer> lamps =
        quantityOn(orders(), PLACED, "LAMP")
            .map(
                count -> {
                  calls.incrementAndGet();
                  return count * 2;
                });

    assertThat(calls).hasValue(1); // the step has run, and run() has not been called
    lamps.run();
    lamps.run();
    assertThat(calls).hasValue(1); // run() hands over the Maybe and runs nothing
    // ANCHOR_END: eager
  }

  @Test
  @DisplayName("a map whose function returns null gives Nothing")
  void turnsANullFromMapIntoNothing() {
    // ANCHOR: null_from_map
    MaybePath<String> held = Path.just("LAMP");

    assertThat(held.map(sku -> (String) null).run()).isEqualTo(Maybe.nothing());
    // ANCHOR_END: null_from_map
  }

  @Test
  @DisplayName("Path.just refuses null, and getOrElse refuses a null default")
  void refusesNullWhereAValueIsPromised() {
    assertThatThrownBy(() -> Path.just((String) null)).isInstanceOf(NullPointerException.class);
    assertThatThrownBy(() -> Path.<String>nothing().getOrElse(null))
        .isInstanceOf(NullPointerException.class);
  }

  @Test
  @DisplayName("fold describes both cases")
  void describesBothCases() {
    assertThat(describe(quantityOn(orders(), PLACED, "LAMP"))).isEqualTo("2 on order");
    assertThat(describe(quantityOn(orders(), PLACED, "CHAIR"))).isEqualTo("none on order");
  }
}
