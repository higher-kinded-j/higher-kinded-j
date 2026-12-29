// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.example.book.effect.focus;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Currency;
import java.util.List;
import java.util.UUID;
import org.higherkindedj.example.book.effect.InMemoryJpaOrders;
import org.higherkindedj.example.book.effect.JpaOrders;
import org.higherkindedj.example.book.optics.cast.Customer;
import org.higherkindedj.example.book.optics.cast.CustomerFocus;
import org.higherkindedj.example.book.optics.cast.EmailAddress;
import org.higherkindedj.example.book.optics.cast.EmailAddressFocus;
import org.higherkindedj.example.book.optics.cast.LineItem;
import org.higherkindedj.example.book.optics.cast.LineItemFocus;
import org.higherkindedj.example.book.optics.cast.Order;
import org.higherkindedj.example.book.optics.cast.OrderFocus;
import org.higherkindedj.example.book.optics.cast.OrderStatus;
import org.higherkindedj.hkt.effect.EitherPath;
import org.higherkindedj.hkt.effect.MaybePath;
import org.higherkindedj.hkt.effect.Path;
import org.higherkindedj.hkt.either.Either;
import org.higherkindedj.hkt.maybe.Maybe;
import org.higherkindedj.optics.focus.AffinePath;
import org.higherkindedj.optics.focus.FocusPath;

/**
 * The code the Effects with Optics page shows: a stored order reached through an effect, and a
 * Focus path used inside that effect. {@code FocusEffectBookTest} holds the claims the page makes,
 * and the book's output gate runs {@link #main} against the comments in the regions.
 */
public final class FocusEffectBook {

  private FocusEffectBook() {}

  static final UUID PLACED = UUID.fromString("00000000-0000-0000-0000-000000000001");
  static final UUID UNKNOWN = UUID.fromString("00000000-0000-0000-0000-000000000009");

  // ANCHOR: paths
  // Where an order's email address is: always there
  static final FocusPath<Order, String> EMAIL = OrderFocus.customer().email().value();

  // Where the line for an item is: there, or not
  static AffinePath<Order, LineItem> lineFor(String sku) {
    return OrderFocus.lines().filter(line -> line.sku().equals(sku)).headOption();
  }

  // ANCHOR_END: paths

  static EitherPath<EditError, Order> find(JpaOrders orders, UUID id) {
    return Path.maybe(orders.findById(id)).toEitherPath(EditError.noSuchOrder(id));
  }

  // ANCHOR: quantity
  // The order may be missing, and so may the line: each has its own error, and no step unwraps
  static EitherPath<EditError, Integer> quantityOf(JpaOrders orders, UUID id, String sku) {
    return find(orders, id)
        .focus(lineFor(sku), EditError.noSuchLine(id, sku))
        .focus(LineItemFocus.quantity());
  }

  // ANCHOR_END: quantity

  // ANCHOR: nested
  // One focus for each level, each keeping the error the search may have given
  static EitherPath<EditError, String> emailStepByStep(JpaOrders orders, UUID id) {
    return find(orders, id) // EitherPath<EditError, Order>
        .focus(OrderFocus.customer()) // EitherPath<EditError, Customer>
        .focus(CustomerFocus.email()) // EitherPath<EditError, EmailAddress>
        .focus(EmailAddressFocus.value()); // EitherPath<EditError, String>
  }

  // ANCHOR_END: nested

  // ANCHOR: both
  static EitherPath<EditError, String> contactEmail(JpaOrders orders, UUID id) {
    return find(orders, id) // effect: the order may be missing
        .focus(EMAIL) // optics: reach the address inside it
        .via(FocusEffectBook::checkEmail); // effect: a step that may refuse it
  }

  static EitherPath<EditError, String> checkEmail(String address) {
    return address.contains("@") ? Path.right(address) : Path.left(EditError.badEmail(address));
  }

  // ANCHOR_END: both

  static Order order(UUID id, String email) {
    return new Order(
        id,
        new Customer("Ada", new EmailAddress(email)),
        List.of(
            new LineItem("LAMP", 2, new BigDecimal("40.00")),
            new LineItem("DESK", 1, new BigDecimal("120.00"))),
        Instant.parse("2026-10-01T09:00:00Z"),
        Currency.getInstance("GBP"),
        OrderStatus.NEW);
  }

  static JpaOrders orders() {
    return InMemoryJpaOrders.of(order(PLACED, "ada@example.com"));
  }

  public static void main(String[] args) {
    JpaOrders orders = orders();
    Order order = order(PLACED, "ada@example.com");

    // ANCHOR: to_effect
    // From an order you hold: the bridge says what "not there" becomes
    Maybe<LineItem> maybeRug = lineFor("RUG").toMaybePath(order).run();
    // Nothing
    Either<EditError, Integer> lamps =
        lineFor("LAMP")
            .toEitherPath(order, EditError.noSuchLine(PLACED, "LAMP"))
            .map(LineItem::quantity)
            .run();
    // Right(2)
    // ANCHOR_END: to_effect
    System.out.println(maybeRug);
    System.out.println(lamps);

    // ANCHOR: focus
    // From an order inside an effect: focus reaches in, and a failure passes through untouched
    Either<EditError, String> email = find(orders, PLACED).focus(EMAIL).run();
    // Right(ada@example.com)
    Either<EditError, String> noOrder = find(orders, UNKNOWN).focus(EMAIL).run();
    // Left(NoSuchOrder[orderId=00000000-0000-0000-0000-000000000009])
    // ANCHOR_END: focus
    System.out.println(email);
    System.out.println(noOrder);

    // ANCHOR: focus_affine
    Either<EditError, Integer> lampCount = quantityOf(orders, PLACED, "LAMP").run();
    // Right(2)
    Either<EditError, Integer> rugCount = quantityOf(orders, PLACED, "RUG").run();
    // Left(NoSuchLine[orderId=00000000-0000-0000-0000-000000000001, sku=RUG])

    // On a MaybePath, a line that is not there is Nothing, and no error is asked for
    MaybePath<LineItem> maybeLine = Path.maybe(orders.findById(PLACED)).focus(lineFor("RUG"));
    // ANCHOR_END: focus_affine
    System.out.println(lampCount);
    System.out.println(rugCount);
    System.out.println(maybeLine.run());

    System.out.println(emailStepByStep(orders, PLACED).run());
    System.out.println(contactEmail(orders, PLACED).run());
  }
}
