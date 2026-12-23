// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.example.book.effect.railway;

import java.io.IOException;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Currency;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.higherkindedj.example.book.effect.Courier;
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
import org.higherkindedj.hkt.effect.TryPath;
import org.higherkindedj.hkt.either.Either;
import org.higherkindedj.hkt.trymonad.Try;

/**
 * The code The Railway page shows: the order service's bill for an order, written first with a
 * null, an exception and a catch block, and then as one chain of steps on two tracks. {@code
 * RailwayBookTest} holds the claims the page makes, and the book's output gate runs {@link #main}
 * against the comments in the regions.
 */
public final class RailwayBook {

  private RailwayBook() {}

  static final UUID PLACED = UUID.fromString("00000000-0000-0000-0000-000000000001");
  static final UUID SHIPPED = UUID.fromString("00000000-0000-0000-0000-000000000002");
  static final UUID UNKNOWN = UUID.fromString("00000000-0000-0000-0000-000000000009");

  static final BigDecimal STANDARD_DELIVERY = new BigDecimal("4.99");
  static final BigDecimal HANDLING = new BigDecimal("2.00");

  /** What an order costs: its goods, and the charge for delivering them. */
  record Bill(UUID orderId, BigDecimal goods, BigDecimal delivery) {}

  // ANCHOR: before
  static Bill billBefore(JpaOrders orders, Courier courier, UUID id) {
    Optional<Order> found = orders.findById(id);
    if (found.isPresent()) {
      Order order = found.get();
      if (order.status() != OrderStatus.SHIPPED) {
        BigDecimal delivery;
        try {
          delivery = courier.quote(order);
        } catch (IOException e) {
          delivery = STANDARD_DELIVERY;
        }
        return new Bill(order.id(), goods(order), delivery);
      } else {
        throw new IllegalStateException("order " + id + " has shipped");
      }
    } else {
      return null;
    }
  }

  // ANCHOR_END: before

  // ANCHOR: after
  static EitherPath<OrderError, Bill> bill(JpaOrders orders, Courier courier, UUID id) {
    return find(orders, id)
        .via(RailwayBook::requireNotShipped)
        .map(order -> new Bill(order.id(), goods(order), delivery(courier, order)));
  }

  // ANCHOR_END: after

  // ANCHOR: steps
  static EitherPath<OrderError, Order> find(JpaOrders orders, UUID id) {
    return Path.maybe(orders.findById(id)).toEitherPath(OrderError.notFound(id));
  }

  static EitherPath<OrderError, Order> requireNotShipped(Order order) {
    return order.status() == OrderStatus.SHIPPED
        ? Path.left(OrderError.alreadyShipped(order.id()))
        : Path.right(order);
  }

  static BigDecimal delivery(Courier courier, Order order) {
    return quote(courier, order).getOrElse(STANDARD_DELIVERY);
  }

  // Try.attempt runs a call that may throw, and holds any exception it threw as a failure
  static TryPath<BigDecimal> quote(Courier courier, Order order) {
    return Path.tryPath(Try.attempt(() -> courier.quote(order)));
  }

  // ANCHOR_END: steps

  static BigDecimal goods(Order order) {
    return order.lines().stream()
        .map(line -> line.price().multiply(BigDecimal.valueOf(line.quantity())))
        .reduce(BigDecimal.ZERO, BigDecimal::add);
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

  static JpaOrders orders() {
    return InMemoryJpaOrders.of(
        order(PLACED, OrderStatus.NEW), order(SHIPPED, OrderStatus.SHIPPED));
  }

  /** A courier that answers with the same quote for every order. */
  static Courier quoting(String amount) {
    BigDecimal quote = new BigDecimal(amount);
    return order -> quote;
  }

  /** A courier that cannot be reached. */
  static Courier unreachable() {
    return order -> {
      throw new IOException("courier unreachable");
    };
  }

  public static void main(String[] args) {
    JpaOrders orders = orders();
    Courier courier = quoting("3.50");
    Courier down = unreachable();
    Order order = order(PLACED, OrderStatus.NEW);

    // ANCHOR: outcomes
    Either<OrderError, Bill> billed = bill(orders, courier, PLACED).run();
    // Right(Bill[orderId=00000000-0000-0000-0000-000000000001, goods=40.00, delivery=3.50])
    Either<OrderError, Bill> courierDown = bill(orders, down, PLACED).run();
    // Right(Bill[orderId=00000000-0000-0000-0000-000000000001, goods=40.00, delivery=4.99])
    Either<OrderError, Bill> missing = bill(orders, courier, UNKNOWN).run();
    // Left(NotFound[orderId=00000000-0000-0000-0000-000000000009])
    Either<OrderError, Bill> shipped = bill(orders, courier, SHIPPED).run();
    // Left(AlreadyShipped[orderId=00000000-0000-0000-0000-000000000002])
    // ANCHOR_END: outcomes
    System.out.println(billed);
    System.out.println(courierDown);
    System.out.println(missing);
    System.out.println(shipped);

    // ANCHOR: map
    Either<OrderError, BigDecimal> goods = find(orders, PLACED).map(RailwayBook::goods).run();
    // Right(40.00)
    Either<OrderError, BigDecimal> noGoods = find(orders, UNKNOWN).map(RailwayBook::goods).run();
    // Left(NotFound[orderId=00000000-0000-0000-0000-000000000009])
    // ANCHOR_END: map
    System.out.println(goods);
    System.out.println(noGoods);

    // ANCHOR: via
    Either<OrderError, OrderStatus> open =
        find(orders, PLACED).via(RailwayBook::requireNotShipped).map(Order::status).run();
    // Right(NEW)
    Either<OrderError, OrderStatus> closed =
        find(orders, SHIPPED).via(RailwayBook::requireNotShipped).map(Order::status).run();
    // Left(AlreadyShipped[orderId=00000000-0000-0000-0000-000000000002])
    // ANCHOR_END: via
    System.out.println(open);
    System.out.println(closed);

    // ANCHOR: recover
    Try<BigDecimal> failed = quote(down, order).run();
    // Failure(java.io.IOException: courier unreachable)
    Try<BigDecimal> recovered = quote(down, order).recover(thrown -> STANDARD_DELIVERY).run();
    // Success(4.99)
    Try<BigDecimal> untouched = quote(courier, order).recover(thrown -> STANDARD_DELIVERY).run();
    // Success(3.50)
    // ANCHOR_END: recover
    System.out.println(failed);
    System.out.println(recovered);
    System.out.println(untouched);

    // ANCHOR: peek
    List<String> seen = new ArrayList<>();
    find(orders, PLACED)
        .peek(found -> seen.add("found " + found.status()))
        .via(RailwayBook::requireNotShipped)
        .peek(allowed -> seen.add("allowed"));
    List<String> log = List.copyOf(seen);
    // [found NEW, allowed]
    // ANCHOR_END: peek
    System.out.println(log);

    // ANCHOR: leaving
    EitherPath<OrderError, Bill> path = bill(orders, courier, PLACED);

    // run() gives the plain value the Path holds, to return or to switch over
    Either<OrderError, Bill> either = path.run();
    // Right(Bill[orderId=00000000-0000-0000-0000-000000000001, goods=40.00, delivery=3.50])

    // fold gives one value from whichever track the Path is on, failure first
    String line = path.fold(error -> "no bill: " + error, made -> "delivery " + made.delivery());
    // delivery 3.50

    // getOrElse gives the success, or a fallback
    BigDecimal charge = quote(down, order).getOrElse(STANDARD_DELIVERY);
    // 4.99
    // ANCHOR_END: leaving
    System.out.println(either);
    System.out.println(line);
    System.out.println(charge);

    // ANCHOR: deferred
    IOPath<BigDecimal> later = Path.ioCallable(() -> courier.quote(order));

    // The courier has not been asked. runSafe() asks, and holds a throw as a failure
    Try<BigDecimal> asked = later.runSafe();
    // Success(3.50)
    // ANCHOR_END: deferred
    System.out.println(asked);
  }
}
