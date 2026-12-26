// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.example.book.effect.migration;

import java.io.IOException;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Currency;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.function.Consumer;
import java.util.function.Supplier;
import org.higherkindedj.example.book.effect.Courier;
import org.higherkindedj.example.book.effect.InMemoryJpaOrders;
import org.higherkindedj.example.book.effect.JpaOrders;
import org.higherkindedj.example.book.effect.PaymentReceipt;
import org.higherkindedj.example.book.effect.StubCourier;
import org.higherkindedj.example.book.effect.focus.EditError;
import org.higherkindedj.example.book.optics.cast.Address;
import org.higherkindedj.example.book.optics.cast.Customer;
import org.higherkindedj.example.book.optics.cast.EmailAddress;
import org.higherkindedj.example.book.optics.cast.LineItem;
import org.higherkindedj.example.book.optics.cast.Order;
import org.higherkindedj.example.book.optics.cast.OrderFocus;
import org.higherkindedj.example.book.optics.cast.OrderStatus;
import org.higherkindedj.hkt.effect.CompletableFuturePath;
import org.higherkindedj.hkt.effect.EitherPath;
import org.higherkindedj.hkt.effect.Path;
import org.higherkindedj.hkt.effect.TryPath;
import org.higherkindedj.hkt.effect.VTaskPath;
import org.higherkindedj.hkt.effect.ValidationPath;
import org.higherkindedj.hkt.either.Either;
import org.higherkindedj.hkt.expression.ForPath;
import org.higherkindedj.hkt.nonemptylist.NonEmptyList;
import org.higherkindedj.hkt.trymonad.Try;
import org.jspecify.annotations.Nullable;

/**
 * The code the migration page shows: six jobs of the order service, each written in plain Java and
 * then on a Path. {@code MigrationBookTest} runs every Before and After on the same inputs and
 * holds them to the same answers, and the book's output gate runs {@link #main} against the
 * comments in the regions.
 */
public final class MigrationBook {

  private MigrationBook() {}

  static final UUID PLACED = UUID.fromString("00000000-0000-0000-0000-000000000001");
  static final UUID UNKNOWN = UUID.fromString("00000000-0000-0000-0000-000000000009");
  static final BigDecimal STANDARD_DELIVERY = new BigDecimal("4.99");

  // ANCHOR: try_before
  static BigDecimal deliveryBefore(Courier courier, Order order, Consumer<String> warn) {
    try {
      return courier.quote(order).add(handling(order));
    } catch (IOException unreachable) {
      warn.accept("no quote, using the standard charge");
      return STANDARD_DELIVERY;
    }
  }

  // ANCHOR_END: try_before

  // ANCHOR: try_after
  static TryPath<BigDecimal> delivery(Courier courier, Order order, Consumer<String> warn) {
    return Path.tryPath(Try.attempt(() -> courier.quote(order)))
        .map(quote -> quote.add(handling(order)))
        .recoverWith(
            thrown -> {
              if (thrown instanceof IOException) {
                warn.accept("no quote, using the standard charge");
                return Path.success(STANDARD_DELIVERY);
              }
              // anything else is a bug, so it stays a failure
              return Path.failure(thrown);
            });
  }

  // ANCHOR_END: try_after

  // ANCHOR: try_leave
  static BigDecimal deliveryOrThrow(Courier courier, Order order, Consumer<String> warn) {
    return delivery(courier, order, warn)
        .run()
        .fold(
            bug -> {
              throw new IllegalStateException("no delivery charge for order " + order.id(), bug);
            },
            charge -> charge);
  }

  // ANCHOR_END: try_leave

  /** A pound for each of the first line's items, so an order with no lines throws. */
  static BigDecimal handling(Order order) {
    return BigDecimal.valueOf(order.lines().getFirst().quantity());
  }

  // ANCHOR: optional_before
  static BigDecimal priceBefore(JpaOrders orders, UUID id, String sku) {
    return orders
        .findById(id)
        .flatMap(order -> lineFor(order, sku))
        .map(LineItem::price)
        .orElse(BigDecimal.ZERO);
  }

  // ANCHOR_END: optional_before

  // ANCHOR: optional_after
  static BigDecimal price(JpaOrders orders, UUID id, String sku) {
    return Path.maybe(orders.findById(id))
        .via(order -> Path.maybe(lineFor(order, sku)))
        .map(LineItem::price)
        .getOrElse(BigDecimal.ZERO);
  }

  // ANCHOR_END: optional_after

  // ANCHOR: optional_typed
  static EitherPath<EditError, BigDecimal> priceOrReason(JpaOrders orders, UUID id, String sku) {
    return Path.maybe(orders.findById(id))
        .toEitherPath(EditError.noSuchOrder(id))
        .via(order -> Path.maybe(lineFor(order, sku)).toEitherPath(EditError.noSuchLine(id, sku)))
        .map(LineItem::price);
  }

  // ANCHOR_END: optional_typed

  static Optional<LineItem> lineFor(Order order, String sku) {
    return order.lines().stream().filter(line -> line.sku().equals(sku)).findFirst();
  }

  // ANCHOR: null_types
  /** What an older courier client returns: the depot and its address may be null. */
  record Tracking(@Nullable Depot lastSeen) {}

  record Depot(@Nullable Address address) {}

  // ANCHOR_END: null_types

  // ANCHOR: null_before
  static String townBefore(Map<UUID, Tracking> trackings, UUID id) {
    Tracking tracking = trackings.get(id);
    if (tracking != null) {
      Depot depot = tracking.lastSeen();
      if (depot != null) {
        Address address = depot.address();
        if (address != null) {
          return address.city();
        }
      }
    }
    return "not known";
  }

  // ANCHOR_END: null_before

  // ANCHOR: null_after
  static String town(Map<UUID, Tracking> trackings, UUID id) {
    return Path.maybe(trackings.get(id))
        .map(Tracking::lastSeen)
        .map(Depot::address)
        .map(Address::city)
        .getOrElse("not known");
  }

  // ANCHOR_END: null_after

  // ANCHOR: future_types
  /** The order service's calls, from a client library that returns futures. */
  interface Calls {
    CompletableFuture<Order> find(UUID id);

    CompletableFuture<BigDecimal> quote(Order order);

    CompletableFuture<PaymentReceipt> charge(Order order, BigDecimal amount);
  }

  // ANCHOR_END: future_types

  // ANCHOR: future_before
  static CompletableFuture<BigDecimal> totalBefore(Calls calls, UUID id) {
    return calls
        .find(id)
        .thenCompose(
            order ->
                calls
                    .quote(order)
                    .exceptionally(thrown -> STANDARD_DELIVERY)
                    .thenApply(delivery -> goods(order).add(delivery)));
  }

  // ANCHOR_END: future_before

  // ANCHOR: future_after
  static CompletableFuturePath<BigDecimal> total(Calls calls, UUID id) {
    return Path.future(calls.find(id)).via(order -> withDelivery(calls, order));
  }

  static CompletableFuturePath<BigDecimal> withDelivery(Calls calls, Order order) {
    return Path.future(calls.quote(order))
        .recover(thrown -> STANDARD_DELIVERY)
        .map(delivery -> goods(order).add(delivery));
  }

  // ANCHOR_END: future_after

  // ANCHOR: future_three_before
  record Paid(Order order, BigDecimal delivery, PaymentReceipt receipt) {}

  static CompletableFuture<Paid> payBefore(Calls calls, UUID id) {
    return calls
        .find(id)
        .thenCompose(
            order ->
                calls
                    .quote(order)
                    .thenCompose(
                        delivery ->
                            calls
                                .charge(order, goods(order).add(delivery))
                                .thenApply(receipt -> new Paid(order, delivery, receipt))));
  }

  // ANCHOR_END: future_three_before

  // ANCHOR: future_three_after
  static VTaskPath<Paid> pay(Calls calls, UUID id) {
    return ForPath.from(waitFor(() -> calls.find(id)))
        .from(order -> waitFor(() -> calls.quote(order)))
        .from(
            // a tuple of the two answers so far: the order, then the quote
            bound -> {
              BigDecimal amount = goods(bound._1()).add(bound._2());
              return waitFor(() -> calls.charge(bound._1(), amount));
            })
        .yield(Paid::new);
  }

  // get() can be interrupted, so a timeout on the path ends on time. join() cannot
  static <A> VTaskPath<A> waitFor(Supplier<CompletableFuture<A>> call) {
    return Path.vtask(
        () -> {
          try {
            return call.get().get();
          } catch (ExecutionException failed) {
            switch (failed.getCause()) { // what the call threw
              case Exception thrown -> throw thrown;
              case Error error -> throw error;
              case null, default -> throw failed;
            }
          }
        });
  }

  // ANCHOR_END: future_three_after

  // ANCHOR: future_timeout
  static VTaskPath<Paid> payWithin(Calls calls, UUID id, Duration limit) {
    return pay(calls, id).withTimeout(limit);
  }

  // ANCHOR_END: future_timeout

  // ANCHOR: errors_before
  record BuyerForm(String name, String email, int quantity) {}

  record Buyer(Customer customer, int quantity) {}

  static Buyer buyerBefore(BuyerForm form) {
    List<String> errors = new ArrayList<>();
    if (form.name().isBlank()) {
      errors.add("a name is required");
    }
    if (!form.email().contains("@")) {
      errors.add("the email address needs an @");
    }
    if (form.quantity() < 1) {
      errors.add("the quantity must be at least 1");
    }
    if (!errors.isEmpty()) {
      throw new IllegalArgumentException(String.join("; ", errors));
    }
    return new Buyer(new Customer(form.name(), new EmailAddress(form.email())), form.quantity());
  }

  // ANCHOR_END: errors_before

  // ANCHOR: errors_after
  static ValidationPath<NonEmptyList<String>, String> name(String raw) {
    return raw.isBlank() ? Path.invalidNel("a name is required") : Path.validNel(raw);
  }

  static ValidationPath<NonEmptyList<String>, EmailAddress> email(String raw) {
    return raw.contains("@")
        ? Path.validNel(new EmailAddress(raw))
        : Path.invalidNel("the email address needs an @");
  }

  static ValidationPath<NonEmptyList<String>, Integer> quantity(int raw) {
    return raw < 1 ? Path.invalidNel("the quantity must be at least 1") : Path.validNel(raw);
  }

  // All three run, and every error is kept
  static ValidationPath<NonEmptyList<String>, Buyer> buyer(BuyerForm form) {
    return name(form.name())
        .zipWith3Accum(
            email(form.email()),
            quantity(form.quantity()),
            (name, email, quantity) -> new Buyer(new Customer(name, email), quantity));
  }

  // ANCHOR_END: errors_after

  // ANCHOR: record_before
  static Order readdressedBefore(Order order, String address) {
    Customer customer = order.customer();
    Customer changed = new Customer(customer.name(), new EmailAddress(address));
    return new Order(
        order.id(), changed, order.lines(), order.placedAt(), order.currency(), order.status());
  }

  // ANCHOR_END: record_before

  // ANCHOR: record_after
  static Order readdressed(Order order, String address) {
    return OrderFocus.customer().email().value().set(address, order);
  }

  // ANCHOR_END: record_after

  // ANCHOR: record_effect
  static EitherPath<EditError, Order> readdress(JpaOrders orders, UUID id, String address) {
    return Path.maybe(orders.findById(id))
        .toEitherPath(EditError.noSuchOrder(id))
        .via(order -> checkEmail(address).map(valid -> readdressed(order, valid)));
  }

  static EitherPath<EditError, String> checkEmail(String address) {
    return address.contains("@") ? Path.right(address) : Path.left(EditError.badEmail(address));
  }

  // ANCHOR_END: record_effect

  static BigDecimal goods(Order order) {
    return order.lines().stream()
        .map(line -> line.price().multiply(BigDecimal.valueOf(line.quantity())))
        .reduce(BigDecimal.ZERO, BigDecimal::add);
  }

  static Order order(UUID id) {
    return new Order(
        id,
        new Customer("Ada", new EmailAddress("ada@example.com")),
        List.of(new LineItem("LAMP", 2, new BigDecimal("40.00"))),
        Instant.parse("2026-10-01T09:00:00Z"),
        Currency.getInstance("GBP"),
        OrderStatus.NEW);
  }

  static JpaOrders orders() {
    return InMemoryJpaOrders.of(order(PLACED));
  }

  public static void main(String[] args) {
    JpaOrders orders = orders();
    Order order = order(PLACED);
    Consumer<String> warn = warning -> System.out.println("warning: " + warning);

    // ANCHOR: try_outcomes
    Try<BigDecimal> quoted = delivery(StubCourier.quoting(), order, warn).run();
    // Success(5.50)
    Try<BigDecimal> standard = delivery(StubCourier.down(), order, warn).run();
    // Success(4.99)
    // ANCHOR_END: try_outcomes
    System.out.println(quoted);
    System.out.println(standard);

    // ANCHOR: optional_outcomes
    Either<EditError, BigDecimal> lamp = priceOrReason(orders, PLACED, "LAMP").run();
    // Right(40.00)
    Either<EditError, BigDecimal> rug = priceOrReason(orders, PLACED, "RUG").run();
    // Left(NoSuchLine[orderId=00000000-0000-0000-0000-000000000001, sku=RUG])
    // ANCHOR_END: optional_outcomes
    System.out.println(lamp);
    System.out.println(rug);
    System.out.println(price(orders, UNKNOWN, "LAMP") + " " + priceBefore(orders, PLACED, "LAMP"));

    Either<NonEmptyList<String>, Buyer> refused =
        buyer(new BuyerForm(" ", "ada", 0)).toEitherPath().run();
    String every = String.join("; ", refused.getLeft().toJavaList());
    System.out.println(every);

    System.out.println(readdressed(order, "ada@example.org").customer().email());
    System.out.println(readdress(orders, PLACED, "nowhere").run());
  }
}
