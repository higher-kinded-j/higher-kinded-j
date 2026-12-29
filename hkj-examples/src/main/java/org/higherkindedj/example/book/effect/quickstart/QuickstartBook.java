// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.example.book.effect.quickstart;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Currency;
import java.util.List;
import java.util.UUID;
import org.higherkindedj.example.book.effect.InMemoryJpaOrders;
import org.higherkindedj.example.book.effect.JpaOrders;
import org.higherkindedj.example.book.foundations.OrderError;
import org.higherkindedj.example.book.optics.cast.Customer;
import org.higherkindedj.example.book.optics.cast.EmailAddress;
import org.higherkindedj.example.book.optics.cast.LineItem;
import org.higherkindedj.example.book.optics.cast.Order;
import org.higherkindedj.example.book.optics.cast.OrderStatus;
import org.higherkindedj.hkt.effect.EitherPath;
import org.higherkindedj.hkt.effect.Path;
import org.higherkindedj.hkt.either.Either;

/**
 * The code the Effect chapter's Quickstart shows: one service method, written as one Effect Path
 * expression, and what it returns for an order that can be paid, one that is not there, and one
 * that has shipped. {@code QuickstartBookTest} holds the claims the page makes, and the book's
 * output gate runs {@link #main} against the comments in the regions.
 */
public final class QuickstartBook {

  private QuickstartBook() {}

  // ANCHOR: service
  static EitherPath<OrderError, Order> markPaid(JpaOrders orders, UUID id) {
    return Path.maybe(orders.findById(id))
        .toEitherPath(OrderError.notFound(id))
        .via(QuickstartBook::requireNotShipped)
        .map(QuickstartBook::paid)
        .map(orders::save);
  }

  // ANCHOR_END: service

  // ANCHOR: rule
  // A business rule: it gives the order back, or says why it refuses
  static EitherPath<OrderError, Order> requireNotShipped(Order order) {
    return order.status() == OrderStatus.SHIPPED
        ? Path.left(OrderError.alreadyShipped(order.id()))
        : Path.right(order);
  }

  // ANCHOR_END: rule

  /** A copy of the order with the status {@code PAID}. */
  static Order paid(Order order) {
    return new Order(
        order.id(),
        order.customer(),
        order.lines(),
        order.placedAt(),
        order.currency(),
        OrderStatus.PAID);
  }

  static Order order(UUID id, OrderStatus status) {
    return new Order(
        id,
        new Customer("Ada", new EmailAddress("ada@example.com")),
        List.of(new LineItem("LAMP", 1, new BigDecimal("40.00"))),
        Instant.parse("2026-10-01T09:00:00Z"),
        Currency.getInstance("GBP"),
        status);
  }

  public static void main(String[] args) {
    UUID placed = UUID.fromString("00000000-0000-0000-0000-000000000001");
    UUID shipped = UUID.fromString("00000000-0000-0000-0000-000000000002");
    UUID unknown = UUID.fromString("00000000-0000-0000-0000-000000000009");
    JpaOrders orders =
        InMemoryJpaOrders.of(order(placed, OrderStatus.NEW), order(shipped, OrderStatus.SHIPPED));

    // ANCHOR: outcomes
    Either<OrderError, Order> paid = markPaid(orders, placed).run();
    // Right(Order[id=00000000-0000-0000-0000-000000000001, ..., status=PAID])
    Either<OrderError, Order> missing = markPaid(orders, unknown).run();
    // Left(NotFound[orderId=00000000-0000-0000-0000-000000000009])
    Either<OrderError, Order> refused = markPaid(orders, shipped).run();
    // Left(AlreadyShipped[orderId=00000000-0000-0000-0000-000000000002])
    // ANCHOR_END: outcomes
    System.out.println(paid);
    System.out.println(missing);
    System.out.println(refused);
  }
}
