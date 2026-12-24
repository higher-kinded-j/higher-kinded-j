// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.example.book.effect.maybe;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Currency;
import java.util.List;
import java.util.Optional;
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
import org.higherkindedj.hkt.effect.MaybePath;
import org.higherkindedj.hkt.effect.OptionalPath;
import org.higherkindedj.hkt.effect.Path;
import org.higherkindedj.hkt.either.Either;
import org.higherkindedj.hkt.maybe.Maybe;
import org.jspecify.annotations.Nullable;

/**
 * The code the MaybePath page shows: a question the order service answers with a value or with
 * nothing, and each operation the page lists, run on that question's values. {@code
 * MaybePathBookTest} holds the claims the page makes, and the book's output gate runs {@link #main}
 * against the comments in the regions.
 */
public final class MaybePathBook {

  private MaybePathBook() {}

  static final UUID PLACED = UUID.fromString("00000000-0000-0000-0000-000000000001");
  static final UUID UNKNOWN = UUID.fromString("00000000-0000-0000-0000-000000000009");

  // ANCHOR: quantity
  // How many of this item are on that order? No order and no such line are both "nothing"
  static MaybePath<Integer> quantityOn(JpaOrders orders, UUID id, String sku) {
    return Path.maybe(orders.findById(id))
        .via(order -> lineFor(order, sku))
        .map(LineItem::quantity);
  }

  static MaybePath<LineItem> lineFor(Order order, String sku) {
    return Path.maybe(order.lines().stream().filter(line -> line.sku().equals(sku)).findFirst());
  }

  // ANCHOR_END: quantity

  // ANCHOR: describe
  static String describe(MaybePath<Integer> quantity) {
    return quantity.fold(() -> "none on order", count -> count + " on order");
  }

  // ANCHOR_END: describe

  static Order order(UUID id) {
    return new Order(
        id,
        new Customer("Ada", new EmailAddress("ada@example.com")),
        List.of(
            new LineItem("LAMP", 2, new BigDecimal("40.00")),
            new LineItem("DESK", 1, new BigDecimal("120.00"))),
        Instant.parse("2026-10-01T09:00:00Z"),
        Currency.getInstance("GBP"),
        OrderStatus.NEW);
  }

  static JpaOrders orders() {
    return InMemoryJpaOrders.of(order(PLACED));
  }

  public static void main(String[] args) {
    JpaOrders orders = orders();

    // ANCHOR: outcomes
    Maybe<Integer> lamps = quantityOn(orders, PLACED, "LAMP").run();
    // Just(2)
    Maybe<Integer> chairs = quantityOn(orders, PLACED, "CHAIR").run();
    // Nothing
    Maybe<Integer> noOrder = quantityOn(orders, UNKNOWN, "LAMP").run();
    // Nothing
    // ANCHOR_END: outcomes
    System.out.println(lamps);
    System.out.println(chairs);
    System.out.println(noOrder);

    Order order = order(PLACED);
    @Nullable String giftNote = null;

    // ANCHOR: creation
    // A value, and nothing
    MaybePath<Order> held = Path.just(order);
    MaybePath<Order> none = Path.nothing();

    // From an Optional, as a Spring Data repository returns: an empty one becomes Nothing
    MaybePath<Order> found = Path.maybe(orders.findById(PLACED));
    MaybePath<Order> missing = Path.maybe(orders.findById(UNKNOWN));

    // From a value that may be null: null becomes Nothing
    MaybePath<String> note = Path.maybe(giftNote);

    // From a Maybe that a method already returned
    MaybePath<Integer> wrapped = Path.maybe(Maybe.just(2));
    // ANCHOR_END: creation

    // ANCHOR: core
    // map changes the value, when there is one
    Maybe<String> customer = found.map(o -> o.customer().name()).run();
    // Just(Ada)

    // via runs a step that may itself find nothing
    Maybe<BigDecimal> deskPrice = found.via(o -> lineFor(o, "DESK")).map(LineItem::price).run();
    // Just(120.00)

    // zipWith joins two values that do not depend on each other: both must be there
    Maybe<Integer> items =
        quantityOn(orders, PLACED, "LAMP")
            .zipWith(quantityOn(orders, PLACED, "DESK"), Integer::sum)
            .run();
    // Just(3)
    Maybe<Integer> withChairs =
        quantityOn(orders, PLACED, "LAMP")
            .zipWith(quantityOn(orders, PLACED, "CHAIR"), Integer::sum)
            .run();
    // Nothing
    // ANCHOR_END: core
    System.out.println(customer);
    System.out.println(deskPrice);
    System.out.println(items);
    System.out.println(withChairs);

    // ANCHOR: recovery
    // orElse tries another Path when this one holds nothing
    Maybe<Integer> chairsOrLamps =
        quantityOn(orders, PLACED, "CHAIR").orElse(() -> quantityOn(orders, PLACED, "LAMP")).run();
    // Just(2)

    // filter keeps a value only if it passes the test
    Maybe<Integer> bulk = quantityOn(orders, PLACED, "LAMP").filter(count -> count >= 10).run();
    // Nothing

    // toEitherPath names the error for "nothing there", once a caller needs a reason
    Either<OrderError, Order> orError = missing.toEitherPath(OrderError.notFound(UNKNOWN)).run();
    // Left(NotFound[orderId=00000000-0000-0000-0000-000000000009])
    // ANCHOR_END: recovery
    System.out.println(chairsOrLamps);
    System.out.println(bulk);
    System.out.println(orError);

    // ANCHOR: extraction
    MaybePath<Integer> chairCount = quantityOn(orders, PLACED, "CHAIR");

    Maybe<Integer> asMaybe = chairCount.run();
    int orZero = chairCount.getOrElse(0);
    // 0
    String described = describe(chairCount);
    // ANCHOR_END: extraction
    System.out.println(orZero);
    System.out.println(described);

    // ANCHOR: optional
    // An OptionalPath holds the Optional itself, and run() gives it back
    OptionalPath<Order> stored = Path.optional(orders.findById(PLACED));
    OptionalPath<Order> absent = Path.absent();
    OptionalPath<String> present = Path.present("LAMP");

    Optional<String> name = stored.map(o -> o.customer().name()).run();
    // Optional[Ada]
    String orGuest = absent.map(o -> o.customer().name()).getOrElse("guest");

    // Cross to a MaybePath for filter, orElse and toEitherPath
    MaybePath<Order> crossed = stored.toMaybePath();
    // ANCHOR_END: optional
    System.out.println(name);
    System.out.println(orGuest);

    EitherPath<OrderError, Order> unused = held.toEitherPath(OrderError.notFound(PLACED));
    System.out.println(
        none.run() + " " + note.run() + " " + wrapped.run() + " " + asMaybe + " " + present.run());
    System.out.println(crossed.run().isJust() + " " + unused.run().isRight());
  }
}
