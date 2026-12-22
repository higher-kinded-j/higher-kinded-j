// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.example.book.effect.quickstart;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.higherkindedj.example.book.effect.quickstart.QuickstartBook.markPaid;
import static org.higherkindedj.example.book.effect.quickstart.QuickstartBook.order;
import static org.higherkindedj.hkt.assertions.EitherAssert.assertThatEither;

import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.higherkindedj.example.book.effect.InMemoryJpaOrders;
import org.higherkindedj.example.book.effect.JpaOrders;
import org.higherkindedj.example.book.foundations.OrderError;
import org.higherkindedj.example.book.optics.cast.Order;
import org.higherkindedj.example.book.optics.cast.OrderStatus;
import org.higherkindedj.hkt.effect.EitherPath;
import org.higherkindedj.hkt.effect.Path;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Holds the claims the Effect chapter's Quickstart makes about its one service method. */
@DisplayName("Quickstart: one service method as one Effect Path expression")
class QuickstartBookTest {

  private static final UUID PLACED = UUID.fromString("00000000-0000-0000-0000-000000000001");
  private static final UUID SHIPPED = UUID.fromString("00000000-0000-0000-0000-000000000002");
  private static final UUID UNKNOWN = UUID.fromString("00000000-0000-0000-0000-000000000009");

  /** A repository that counts the searches and saves it is asked for. */
  private static final class CountingOrders implements JpaOrders {
    private final JpaOrders orders =
        InMemoryJpaOrders.of(order(PLACED, OrderStatus.NEW), order(SHIPPED, OrderStatus.SHIPPED));
    private final AtomicInteger searches = new AtomicInteger();
    private final AtomicInteger saves = new AtomicInteger();

    @Override
    public Optional<Order> findById(UUID id) {
      searches.incrementAndGet();
      return orders.findById(id);
    }

    @Override
    public Order save(Order order) {
      saves.incrementAndGet();
      return orders.save(order);
    }
  }

  @Test
  @DisplayName("an order that can be paid comes back paid, and is stored paid")
  void paysAnOrder() {
    CountingOrders orders = new CountingOrders();

    assertThatEither(markPaid(orders, PLACED).run())
        .isRight()
        .hasRight(order(PLACED, OrderStatus.PAID));
    assertThat(orders.findById(PLACED)).contains(order(PLACED, OrderStatus.PAID));
    assertThat(orders.saves).hasValue(1);
  }

  @Test
  @DisplayName("an order that is not there gives NotFound, and nothing is saved")
  void reportsAMissingOrder() {
    CountingOrders orders = new CountingOrders();

    assertThatEither(markPaid(orders, UNKNOWN).run())
        .isLeft()
        .hasLeft(OrderError.notFound(UNKNOWN));
    assertThat(orders.saves).hasValue(0);
  }

  @Test
  @DisplayName("a shipped order gives AlreadyShipped, not NotFound, and is not saved")
  void refusesAShippedOrder() {
    CountingOrders orders = new CountingOrders();

    assertThatEither(markPaid(orders, SHIPPED).run())
        .isLeft()
        .hasLeft(OrderError.alreadyShipped(SHIPPED));
    assertThat(orders.searches).hasValue(1);
    assertThat(orders.saves).hasValue(0);
    assertThat(orders.findById(SHIPPED)).contains(order(SHIPPED, OrderStatus.SHIPPED));
  }

  @Test
  @DisplayName("an exception from the repository is thrown by the method, not held as a Left")
  void throwsWhatTheRepositoryThrows() {
    IllegalStateException down = new IllegalStateException("the database is down");
    JpaOrders failsToSearch =
        new JpaOrders() {
          @Override
          public Optional<Order> findById(UUID id) {
            throw down;
          }

          @Override
          public Order save(Order order) {
            return order;
          }
        };
    JpaOrders failsToSave =
        new JpaOrders() {
          @Override
          public Optional<Order> findById(UUID id) {
            return Optional.of(order(id, OrderStatus.NEW));
          }

          @Override
          public Order save(Order order) {
            throw down;
          }
        };

    assertThatThrownBy(() -> markPaid(failsToSearch, PLACED)).isSameAs(down);
    assertThatThrownBy(() -> markPaid(failsToSave, PLACED)).isSameAs(down);
  }

  @Test
  @DisplayName(
      "checkpoint: a rule moved after the save guards nothing, and the shipped order is paid")
  void ruleMovedLastGuardsNothing() {
    CountingOrders orders = new CountingOrders();

    EitherPath<OrderError, Order> ruleLast =
        Path.maybe(orders.findById(SHIPPED))
            .toEitherPath(OrderError.notFound(SHIPPED))
            .map(QuickstartBook::paid)
            .map(orders::save)
            .via(QuickstartBook::requireNotShipped);

    assertThatEither(ruleLast.run()).isRight().hasRight(order(SHIPPED, OrderStatus.PAID));
    assertThat(orders.findById(SHIPPED)).contains(order(SHIPPED, OrderStatus.PAID));
  }

  @Test
  @DisplayName(
      "the method has done its work by the time it returns: run() only hands over the result")
  void hasRunByTheTimeItReturns() {
    CountingOrders orders = new CountingOrders();

    // ANCHOR: eager
    EitherPath<OrderError, Order> path = markPaid(orders, PLACED);

    // Nothing has called run() yet, and the order has been found and saved
    assertThat(orders.searches).hasValue(1);
    assertThat(orders.saves).hasValue(1);

    // Calling run() twice searches and saves nothing more
    assertThatEither(path.run()).isRight();
    assertThatEither(path.run()).isRight();
    assertThat(orders.searches).hasValue(1);
    assertThat(orders.saves).hasValue(1);
    // ANCHOR_END: eager
  }
}
