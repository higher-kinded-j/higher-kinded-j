// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.example.book.effect.production;

import java.io.IOException;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Currency;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import org.higherkindedj.example.book.effect.InMemoryJpaOrders;
import org.higherkindedj.example.book.effect.JpaOrders;
import org.higherkindedj.example.book.foundations.OrderError;
import org.higherkindedj.example.book.optics.cast.Customer;
import org.higherkindedj.example.book.optics.cast.EmailAddress;
import org.higherkindedj.example.book.optics.cast.LineItem;
import org.higherkindedj.example.book.optics.cast.Order;
import org.higherkindedj.example.book.optics.cast.OrderStatus;
import org.higherkindedj.hkt.effect.EitherPath;
import org.higherkindedj.hkt.effect.IOPath;
import org.higherkindedj.hkt.effect.Path;
import org.higherkindedj.hkt.effect.VResultPath;
import org.higherkindedj.hkt.effect.VTaskPath;

/**
 * The code the Production Readiness page shows: steps that throw, on an eager Path and on deferred
 * ones, and a count that recurses. {@code ProductionBookTest} holds the traces the page prints and
 * the claims it makes.
 */
public final class ProductionBook {

  private ProductionBook() {}

  static final UUID PLACED = UUID.fromString("00000000-0000-0000-0000-000000000001");
  static final UUID EMPTY = UUID.fromString("00000000-0000-0000-0000-000000000002");
  static final int PAGE_SIZE = 50;

  static EitherPath<OrderError, Order> find(JpaOrders orders, UUID id) {
    return Path.maybe(orders.findById(id)).toEitherPath(OrderError.notFound(id));
  }

  // ANCHOR: eager
  static EitherPath<OrderError, String> label(JpaOrders orders, UUID id) {
    return find(orders, id).map(ProductionBook::firstItem);
  }

  // The bug: an order with no lines has no first item
  static String firstItem(Order order) {
    return order.lines().getFirst().sku();
  }

  // ANCHOR_END: eager

  // ANCHOR: deferred
  static IOPath<String> labelLater(JpaOrders orders, UUID id) {
    return Path.io(() -> orders.findById(id).orElseThrow()).map(ProductionBook::firstItem);
  }

  static String print(IOPath<String> label) {
    return label.unsafeRun();
  }

  // ANCHOR_END: deferred

  // ANCHOR: checked
  static VTaskPath<BigDecimal> quoteLater(Order order) {
    return Path.vtask(() -> quote(order));
  }

  // The courier cannot be reached
  static BigDecimal quote(Order order) throws IOException {
    throw new IOException("courier unreachable");
  }

  static String printQuote(VTaskPath<BigDecimal> quote) {
    return quote.unsafeRun().toString();
  }

  // ANCHOR_END: checked

  // ANCHOR: peek
  static EitherPath<OrderError, String> labelTraced(
      JpaOrders orders, UUID id, Consumer<String> debug) {
    return find(orders, id)
        .peek(order -> debug.accept("found " + order.id() + ", lines: " + order.lines().size()))
        .map(ProductionBook::firstItem);
  }

  // ANCHOR_END: peek

  // ANCHOR: recursion
  // The mistake: each call waits on the stack for the count of the next page
  static EitherPath<OrderError, Integer> countFrom(int pagesLeft) {
    return pagesLeft == 0
        ? Path.right(0)
        : ordersOnPage(pagesLeft).via(n -> countFrom(pagesLeft - 1).map(rest -> n + rest));
  }

  // ANCHOR_END: recursion

  /** One page's count, which a real service would fetch, and which could fail. */
  static EitherPath<OrderError, Integer> ordersOnPage(int page) {
    return Path.right(PAGE_SIZE);
  }

  // ANCHOR: deferred_recursion
  static VResultPath<OrderError, Integer> countLater(int pagesLeft) {
    return pagesLeft == 0
        ? Path.vresultRight(0)
        : Path.vresultDefer(() -> ordersOnPage(pagesLeft).run())
            .via(n -> countLater(pagesLeft - 1).map(rest -> n + rest));
  }

  // ANCHOR_END: deferred_recursion

  static Order order(UUID id, List<LineItem> lines) {
    return new Order(
        id,
        new Customer("Ada", new EmailAddress("ada@example.com")),
        lines,
        Instant.parse("2026-10-01T09:00:00Z"),
        Currency.getInstance("GBP"),
        OrderStatus.NEW);
  }

  static JpaOrders orders() {
    return InMemoryJpaOrders.of(
        order(PLACED, List.of(new LineItem("LAMP", 2, new BigDecimal("40.00")))),
        order(EMPTY, List.of()));
  }
}
