// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.example.book.effect.focus;

import static org.higherkindedj.example.book.effect.focus.FocusEffectBook.PLACED;
import static org.higherkindedj.example.book.effect.focus.FocusEffectBook.UNKNOWN;
import static org.higherkindedj.example.book.effect.focus.FocusEffectBook.find;
import static org.higherkindedj.example.book.effect.focus.FocusEffectBook.lineFor;
import static org.higherkindedj.example.book.effect.focus.FocusEffectBook.orders;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.higherkindedj.example.book.effect.JpaOrders;
import org.higherkindedj.example.book.optics.cast.LineItem;
import org.higherkindedj.example.book.optics.cast.LineItemFocus;
import org.higherkindedj.example.book.optics.cast.Order;
import org.higherkindedj.example.book.optics.cast.OrderFocus;
import org.higherkindedj.hkt.effect.EitherPath;
import org.higherkindedj.hkt.effect.Path;
import org.higherkindedj.hkt.either.Either;
import org.higherkindedj.optics.focus.TraversalPath;

/**
 * The code the worked example of effects and optics shows: one change to a stored order, written by
 * hand and then with an Effect Path and a Focus path. {@code SetQuantityBookTest} holds that the
 * two agree, and the book's output gate runs {@link #main} against the comments in the regions.
 */
public final class SetQuantityBook {

  private SetQuantityBook() {}

  // ANCHOR: by_hand
  static Either<EditError, Order> setQuantityByHand(
      JpaOrders orders, UUID id, String sku, int quantity) {

    // 1. Find the order
    Optional<Order> found = orders.findById(id);
    if (found.isEmpty()) {
      return Either.left(EditError.noSuchOrder(id));
    }
    Order order = found.get();

    // 2. Find the line
    LineItem line = null;
    for (LineItem candidate : order.lines()) {
      if (candidate.sku().equals(sku)) {
        line = candidate;
        break;
      }
    }
    if (line == null) {
      return Either.left(EditError.noSuchLine(id, sku));
    }

    // 3. Check the new quantity
    if (quantity < 1) {
      return Either.left(EditError.badQuantity(quantity));
    }

    // 4. Build the order again, with one number changed
    List<LineItem> lines = new ArrayList<>();
    for (LineItem existing : order.lines()) {
      lines.add(
          existing.sku().equals(sku)
              ? new LineItem(existing.sku(), quantity, existing.price())
              : existing);
    }
    return Either.right(
        new Order(
            order.id(),
            order.customer(),
            List.copyOf(lines),
            order.placedAt(),
            order.currency(),
            order.status()));
  }

  // ANCHOR_END: by_hand

  // ANCHOR: with_paths
  static EitherPath<EditError, Order> setQuantity(
      JpaOrders orders, UUID id, String sku, int quantity) {
    return find(orders, id)
        .via(
            order ->
                lineFor(sku)
                    .toEitherPath(order, EditError.noSuchLine(id, sku))
                    .via(line -> checkQuantity(quantity))
                    .map(valid -> quantityOfLine(sku).setAll(valid, order)));
  }

  // Where the quantity of that item's line is, for the write
  static TraversalPath<Order, Integer> quantityOfLine(String sku) {
    return OrderFocus.lines().filter(line -> line.sku().equals(sku)).via(LineItemFocus.quantity());
  }

  static EitherPath<EditError, Integer> checkQuantity(int quantity) {
    return quantity >= 1 ? Path.right(quantity) : Path.left(EditError.badQuantity(quantity));
  }

  // ANCHOR_END: with_paths

  // ANCHOR: current
  // Already inside an effect: focus reaches into the order it holds
  static EitherPath<EditError, Integer> currentQuantity(JpaOrders orders, UUID id, String sku) {
    return find(orders, id)
        .focus(lineFor(sku), EditError.noSuchLine(id, sku))
        .focus(LineItemFocus.quantity());
  }

  // ANCHOR_END: current

  static String lines(Either<EditError, Order> result) {
    return result.fold(
        EditError::toString,
        order ->
            order.lines().stream().map(line -> line.sku() + " x" + line.quantity()).toList() + "");
  }

  public static void main(String[] args) {
    JpaOrders orders = orders();

    // ANCHOR: outcomes
    String changed = lines(setQuantity(orders, PLACED, "LAMP", 5).run());
    // [LAMP x5, DESK x1]
    Either<EditError, Order> noOrder = setQuantity(orders, UNKNOWN, "LAMP", 5).run();
    // Left(NoSuchOrder[orderId=00000000-0000-0000-0000-000000000009])
    Either<EditError, Order> noLine = setQuantity(orders, PLACED, "RUG", 5).run();
    // Left(NoSuchLine[orderId=00000000-0000-0000-0000-000000000001, sku=RUG])
    Either<EditError, Order> badQuantity = setQuantity(orders, PLACED, "LAMP", 0).run();
    // Left(BadQuantity[quantity=0])
    // ANCHOR_END: outcomes
    System.out.println(changed);
    System.out.println(noOrder);
    System.out.println(noLine);
    System.out.println(badQuantity);
    System.out.println(currentQuantity(orders, PLACED, "LAMP").run());
  }
}
