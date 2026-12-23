// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.example.book.effect.capstone;

import static org.higherkindedj.example.book.effect.StubServices.courier;
import static org.higherkindedj.example.book.effect.StubServices.liveRates;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.Currency;
import java.util.List;
import java.util.UUID;
import org.higherkindedj.example.book.effect.InMemoryJpaOrders;
import org.higherkindedj.example.book.effect.JpaOrders;
import org.higherkindedj.example.book.effect.PaymentGateway;
import org.higherkindedj.example.book.effect.StubGateway;
import org.higherkindedj.example.book.effect.StubNotifier;
import org.higherkindedj.example.book.effect.capstone.OrderService.Placed;
import org.higherkindedj.example.book.effect.validation.ValidationPathBook.LineRequest;
import org.higherkindedj.example.book.effect.validation.ValidationPathBook.OrderRequest;
import org.higherkindedj.example.book.foundations.OrderError;
import org.higherkindedj.example.book.optics.cast.Customer;
import org.higherkindedj.example.book.optics.cast.EmailAddress;
import org.higherkindedj.example.book.optics.cast.LineItem;
import org.higherkindedj.example.book.optics.cast.Order;
import org.higherkindedj.example.book.optics.cast.OrderStatus;
import org.higherkindedj.hkt.either.Either;
import org.higherkindedj.hkt.resilience.CircuitBreaker;

/**
 * Runs the capstone's {@link OrderService} on the orders its page shows, and prints each outcome.
 * The book's output gate runs {@link #main} against the comments in the regions.
 */
public final class PlacingAnOrderBook {

  private PlacingAnOrderBook() {}

  static final UUID PLACED = UUID.fromString("00000000-0000-0000-0000-000000000001");
  static final UUID SHIPPED = UUID.fromString("00000000-0000-0000-0000-000000000002");
  static final UUID PAID = UUID.fromString("00000000-0000-0000-0000-000000000003");
  static final UUID UNKNOWN = UUID.fromString("00000000-0000-0000-0000-000000000009");

  static final Duration LIMIT = Duration.ofSeconds(2);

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
        order(PLACED, OrderStatus.NEW),
        order(SHIPPED, OrderStatus.SHIPPED),
        order(PAID, OrderStatus.PAID));
  }

  static OrderRequest good() {
    return new OrderRequest("Ada", "ada@example.com", List.of(new LineRequest("LAMP", 1)));
  }

  static OrderRequest bad() {
    return new OrderRequest(
        " ", "ada.example.com", List.of(new LineRequest("LAMP", 1), new LineRequest("DESK", 0)));
  }

  /** A service over fresh orders, live rates, a courier and a notifier that all answer. */
  static OrderService service(PaymentGateway gateway) {
    return new OrderService(
        orders(),
        liveRates(),
        courier(),
        gateway,
        StubNotifier.sending(),
        CircuitBreaker.withDefaults(),
        LIMIT);
  }

  public static void main(String[] args) {
    OrderService service = service(StubGateway.accepting());
    OrderService refusing = service(StubGateway.declining("insufficient_funds"));

    // ANCHOR: outcomes
    Either<OrderError, Placed> placed = service.place(PLACED, good()).unsafeRun();
    // Right(Placed[orderId=00000000-0000-0000-0000-000000000001, customer=Ada, amount=43.50,
    //   euros=50.90, reference=ch_00000000, notified=true])
    Either<OrderError, Placed> again = service.place(PLACED, good()).unsafeRun();
    // Left(AlreadyPaid[orderId=00000000-0000-0000-0000-000000000001])
    Either<OrderError, Placed> rejected = service.place(PLACED, bad()).unsafeRun();
    // Left(Rejected[orderId=00000000-0000-0000-0000-000000000001, faults=NonEmptyList[name: is
    //   required, email: is not an email address, lines.1.quantity: must be at least 1]])
    Either<OrderError, Placed> missing = service.place(UNKNOWN, good()).unsafeRun();
    // Left(NotFound[orderId=00000000-0000-0000-0000-000000000009])
    Either<OrderError, Placed> declined = refusing.place(PLACED, good()).unsafeRun();
    // Left(PaymentDeclined[orderId=00000000-0000-0000-0000-000000000001,
    //   code=insufficient_funds])
    // ANCHOR_END: outcomes
    System.out.println(placed);
    System.out.println(again);
    System.out.println(rejected);
    System.out.println(missing);
    System.out.println(declined);
  }
}
