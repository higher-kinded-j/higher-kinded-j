// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.example.book.effect.focus;

import static org.assertj.core.api.Assertions.assertThat;
import static org.higherkindedj.example.book.effect.focus.FocusEffectBook.PLACED;
import static org.higherkindedj.example.book.effect.focus.FocusEffectBook.UNKNOWN;
import static org.higherkindedj.example.book.effect.focus.FocusEffectBook.contactEmail;
import static org.higherkindedj.example.book.effect.focus.FocusEffectBook.emailStepByStep;
import static org.higherkindedj.example.book.effect.focus.FocusEffectBook.order;
import static org.higherkindedj.example.book.effect.focus.FocusEffectBook.orders;
import static org.higherkindedj.example.book.effect.focus.FocusEffectBook.quantityOf;
import static org.higherkindedj.example.book.effect.focus.SetQuantityBook.currentQuantity;
import static org.higherkindedj.example.book.effect.focus.SetQuantityBook.setQuantity;
import static org.higherkindedj.example.book.effect.focus.SetQuantityBook.setQuantityByHand;
import static org.higherkindedj.hkt.assertions.EitherAssert.assertThatEither;

import java.util.List;
import java.util.UUID;
import org.higherkindedj.example.book.effect.InMemoryJpaOrders;
import org.higherkindedj.example.book.effect.JpaOrders;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Holds the claims the two Effects with Optics pages make about a stored order. */
@DisplayName("Effects with optics: reaching into an order an effect holds")
class FocusEffectBookTest {

  @Test
  @DisplayName("focus keeps the search's error, and an absent line gives the error named for it")
  void keepsEachError() {
    assertThatEither(quantityOf(orders(), PLACED, "LAMP").run()).hasRight(2);
    assertThatEither(quantityOf(orders(), UNKNOWN, "LAMP").run())
        .hasLeft(new EditError.NoSuchOrder(UNKNOWN));
    assertThatEither(quantityOf(orders(), PLACED, "RUG").run())
        .hasLeft(new EditError.NoSuchLine(PLACED, "RUG"));
  }

  @Test
  @DisplayName("one focus per level and one composed path reach the same address")
  void reachesTheSameAddressEitherWay() {
    assertThatEither(emailStepByStep(orders(), PLACED).run()).hasRight("ada@example.com");
    assertThatEither(contactEmail(orders(), PLACED).run()).hasRight("ada@example.com");
  }

  @Test
  @DisplayName("a step after focus can refuse what it reached")
  void refusesABadAddress() {
    JpaOrders orders = InMemoryJpaOrders.of(order(PLACED, "ada at example"));

    assertThatEither(contactEmail(orders, PLACED).run())
        .hasLeft(new EditError.BadEmail("ada at example"));
  }

  @Test
  @DisplayName("the version with Paths agrees with the one written by hand, outcome for outcome")
  void agreesWithTheVersionWrittenByHand() {
    record Case(UUID id, String sku, int quantity) {}
    List<Case> cases =
        List.of(
            new Case(PLACED, "LAMP", 5),
            new Case(UNKNOWN, "LAMP", 5),
            new Case(PLACED, "RUG", 5),
            new Case(PLACED, "LAMP", 0));

    for (Case c : cases) {
      assertThat(setQuantity(orders(), c.id(), c.sku(), c.quantity()).run())
          .as("%s", c)
          .isEqualTo(setQuantityByHand(orders(), c.id(), c.sku(), c.quantity()));
    }
  }

  @Test
  @DisplayName("the change touches one line and leaves the rest of the order as it was")
  void changesOneLineOnly() {
    var changed = setQuantity(orders(), PLACED, "LAMP", 5).run().getRight();

    assertThat(changed.lines().get(0).quantity()).isEqualTo(5);
    assertThat(changed.lines().get(1)).isEqualTo(order(PLACED, "ada@example.com").lines().get(1));
    assertThat(changed.customer()).isEqualTo(order(PLACED, "ada@example.com").customer());
  }

  @Test
  @DisplayName("an order that is missing is reported before a bad quantity")
  void reportsTheFirstFailure() {
    assertThatEither(setQuantity(orders(), UNKNOWN, "LAMP", 0).run())
        .hasLeft(new EditError.NoSuchOrder(UNKNOWN));
    assertThatEither(currentQuantity(orders(), PLACED, "DESK").run()).hasRight(1);
  }
}
