// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.example.book.effect.vstream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.higherkindedj.example.book.effect.vstream.VStreamPathBook.allOrders;
import static org.higherkindedj.example.book.effect.vstream.VStreamPathBook.id;
import static org.higherkindedj.example.book.effect.vstream.VStreamPathBook.nextToShip;
import static org.higherkindedj.example.book.effect.vstream.VStreamPathBook.store;

import java.util.List;
import java.util.UUID;
import org.higherkindedj.example.book.effect.vstream.VStreamPathBook.OrderPages;
import org.higherkindedj.example.book.optics.cast.Order;
import org.higherkindedj.hkt.effect.Path;
import org.higherkindedj.hkt.effect.VTaskPath;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Holds the claims the VStreamPath page makes about a walk through stored orders. */
@DisplayName("VStreamPath: a stream pulled a page at a time")
class VStreamPathBookTest {

  @Test
  @DisplayName("building the stream and its terminal operation fetches no page")
  void fetchesNothingUntilRun() {
    OrderPages store = store();

    VTaskPath<List<UUID>> next = nextToShip(store, 2);

    assertThat(store.fetched()).isZero();
    assertThat(next.unsafeRun()).containsExactly(id(1), id(2));
  }

  @Test
  @DisplayName("the stream pulls only the pages its consumer needs")
  void pullsOnlyThePagesNeeded() {
    // ANCHOR: pulled
    OrderPages store = store();

    nextToShip(store, 2).unsafeRun(); // both are on the first page
    assertThat(store.fetched()).isEqualTo(1);

    OrderPages again = store();
    nextToShip(again, 3).unsafeRun(); // the third new order is on the third page
    assertThat(again.fetched()).isEqualTo(3);
    // ANCHOR_END: pulled
  }

  @Test
  @DisplayName("collecting every order reads each page, and one more to learn there are no more")
  void readsEveryPageToCollectAll() {
    OrderPages store = store();

    List<Order> all = allOrders(store).toList().unsafeRun();

    assertThat(all).hasSize(6);
    assertThat(store.fetched()).isEqualTo(4);
  }

  @Test
  @DisplayName("each run of the terminal task walks the store again")
  void walksAgainOnEachRun() {
    OrderPages store = store();
    VTaskPath<List<UUID>> next = nextToShip(store, 2);

    next.unsafeRun();
    next.unsafeRun();

    assertThat(store.fetched()).isEqualTo(2);
  }

  @Test
  @DisplayName("a terminal operation's VTaskPath takes further steps")
  void chainsAfterATerminalOperation() {
    String summary =
        Path.vstreamRange(1, 1001)
            .filter(n -> n % 7 == 0)
            .take(10)
            .toList()
            .map(list -> "Found " + list.size() + " multiples of 7")
            .unsafeRun();

    assertThat(summary).isEqualTo("Found 10 multiples of 7");
  }

  @Test
  @DisplayName("a stream holds no null: vstreamPure refuses one, and a null from map fails the run")
  void holdsNoNull() {
    assertThatThrownBy(() -> Path.vstreamPure((String) null))
        .isInstanceOf(NullPointerException.class);
    assertThat(Path.vstreamOf("LAMP").map(sku -> (String) null).toList().runSafe().isFailure())
        .isTrue();
  }
}
