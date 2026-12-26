// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.example.book.effect.cookbook;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Currency;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;
import org.higherkindedj.example.book.effect.InMemoryJpaOrders;
import org.higherkindedj.example.book.effect.JpaOrders;
import org.higherkindedj.example.book.effect.PaymentGateway;
import org.higherkindedj.example.book.effect.PaymentReceipt;
import org.higherkindedj.example.book.effect.Rates;
import org.higherkindedj.example.book.effect.StubGateway;
import org.higherkindedj.example.book.effect.StubRates;
import org.higherkindedj.example.book.foundations.CheckoutError;
import org.higherkindedj.example.book.foundations.OrderError;
import org.higherkindedj.example.book.optics.cast.Address;
import org.higherkindedj.example.book.optics.cast.Customer;
import org.higherkindedj.example.book.optics.cast.EmailAddress;
import org.higherkindedj.example.book.optics.cast.LineItem;
import org.higherkindedj.example.book.optics.cast.Order;
import org.higherkindedj.example.book.optics.cast.OrderStatus;
import org.higherkindedj.hkt.effect.EitherPath;
import org.higherkindedj.hkt.effect.Path;
import org.higherkindedj.hkt.effect.TryPath;
import org.higherkindedj.hkt.effect.ValidationPath;
import org.higherkindedj.hkt.either.Either;
import org.higherkindedj.hkt.nonemptylist.NonEmptyList;
import org.higherkindedj.hkt.trymonad.Try;
import org.higherkindedj.hkt.validated.FieldError;
import org.higherkindedj.hkt.validated.Validated;

/**
 * The recipes the Cookbook page shows, on the order service. {@code CookbookBookTest} holds what
 * the page says of each one, and the book's output gate runs {@link #main} against the comments in
 * the regions.
 */
public final class CookbookBook {

  private CookbookBook() {}

  static final UUID PLACED = UUID.fromString("00000000-0000-0000-0000-000000000001");
  static final UUID SHIPPED = UUID.fromString("00000000-0000-0000-0000-000000000002");
  static final UUID UNKNOWN = UUID.fromString("00000000-0000-0000-0000-000000000009");
  static final BigDecimal FIXED_RATE = new BigDecimal("1.15");

  // ANCHOR: nested_types
  record BuyerForm(String name, String email) {}

  record AddressForm(String street, String city, String postcode) {}

  record CheckoutForm(BuyerForm buyer, AddressForm deliverTo) {}

  /** The same form once every part of it has passed its check. */
  record Checkout(Customer buyer, Address deliverTo) {}

  // ANCHOR_END: nested_types

  // ANCHOR: nested
  static ValidationPath<NonEmptyList<FieldError>, Checkout> checkout(CheckoutForm form) {
    return Path.fields()
        .field("buyer", buyer(form.buyer()))
        .field("deliverTo", address(form.deliverTo()))
        .apply(Checkout::new);
  }

  static ValidationPath<NonEmptyList<FieldError>, Customer> buyer(BuyerForm form) {
    if (form == null) { // the client left the whole part out
      return Path.invalidNel(FieldError.of("is required"));
    }
    return Path.fields()
        .field("name", required(form.name()))
        .field("email", email(form.email()))
        .apply(Customer::new);
  }

  static ValidationPath<NonEmptyList<FieldError>, Address> address(AddressForm form) {
    if (form == null) {
      return Path.invalidNel(FieldError.of("is required"));
    }
    return Path.fields()
        .field("street", required(form.street()))
        .field("city", required(form.city()))
        .field("postcode", required(form.postcode()))
        .apply(Address::new);
  }

  // ANCHOR_END: nested

  // ANCHOR: nested_optional
  static ValidationPath<NonEmptyList<FieldError>, Optional<Address>> billing(AddressForm form) {
    return form == null ? Path.validNel(Optional.empty()) : address(form).map(Optional::of);
  }

  // ANCHOR_END: nested_optional

  // ANCHOR: nested_checks
  static ValidationPath<NonEmptyList<FieldError>, String> required(String raw) {
    return raw == null || raw.isBlank()
        ? Path.invalidNel(FieldError.of("is required"))
        : Path.validNel(raw);
  }

  static ValidationPath<NonEmptyList<FieldError>, EmailAddress> email(String raw) {
    return raw != null && raw.contains("@")
        ? Path.validNel(new EmailAddress(raw))
        : Path.invalidNel(FieldError.of("is not an email address"));
  }

  // ANCHOR_END: nested_checks

  // ANCHOR: boundary
  static EitherPath<OrderError, Order> find(JpaOrders orders, UUID id) {
    return Path.maybe(orders.findById(id)).toEitherPath(OrderError.notFound(id));
  }

  static EitherPath<OrderError, Order> findChangeable(JpaOrders orders, UUID id) {
    return find(orders, id)
        .via(
            order ->
                order.status() == OrderStatus.SHIPPED
                    ? Path.left(OrderError.alreadyShipped(id))
                    : Path.right(order));
  }

  // ANCHOR_END: boundary

  // ANCHOR: fallback
  static TryPath<BigDecimal> rate(Rates live, Rates stored, Consumer<String> warn) {
    return ask(live)
        .peekFailure(thrown -> warn.accept("live rate: " + thrown))
        .orElse(() -> ask(stored))
        .peekFailure(thrown -> warn.accept("stored rate: " + thrown))
        .recover(thrown -> FIXED_RATE);
  }

  static TryPath<BigDecimal> ask(Rates rates) {
    return Path.tryPath(Try.attempt(rates::toEuros));
  }

  // ANCHOR_END: fallback

  // ANCHOR: enrich
  /** Which step failed, for which order, with the error that stopped it still inside. */
  record StepFailed(String step, UUID orderId, OrderError cause) {}

  static <A> EitherPath<StepFailed, A> during(
      String step, UUID orderId, EitherPath<OrderError, A> path) {
    return path.mapError(cause -> new StepFailed(step, orderId, cause));
  }

  static EitherPath<StepFailed, PaymentReceipt> pay(
      JpaOrders orders, PaymentGateway gateway, UUID id) {
    return during("find", id, find(orders, id))
        .via(order -> during("charge", id, charge(gateway, order)));
  }

  // ANCHOR_END: enrich

  // ANCHOR: flattened
  // The mistake: the text cannot say whether the card was refused or the order was missing
  static EitherPath<String, PaymentReceipt> payFlattened(
      JpaOrders orders, PaymentGateway gateway, UUID id) {
    return find(orders, id)
        .via(order -> charge(gateway, order))
        .mapError(cause -> "payment failed");
  }

  // ANCHOR_END: flattened

  static EitherPath<OrderError, PaymentReceipt> charge(PaymentGateway gateway, Order order) {
    return Path.either(gateway.charge(order, goods(order)))
        .mapError(refused -> CheckoutError.paymentDeclined(order.id(), refused.code()));
  }

  // ANCHOR: logged
  static <E, A> EitherPath<E, A> orDefault(
      EitherPath<E, A> path, A fallback, String step, Consumer<String> warn) {
    return path.recover(
        error -> {
          warn.accept(step + " failed: " + error + ". Using " + fallback);
          return fallback;
        });
  }

  // ANCHOR_END: logged

  // ANCHOR: expose
  // For a caller that expects an Optional: the reason is dropped here, on purpose
  static Optional<Order> findOptional(JpaOrders orders, UUID id) {
    return find(orders, id).toOptionalPath().run();
  }

  // For a caller that expects an exception: it carries the error, not only its text
  static Order getChangeable(JpaOrders orders, UUID id) {
    return findChangeable(orders, id)
        .run()
        .fold(
            error -> {
              throw new OrderRefused(error);
            },
            order -> order);
  }

  static final class OrderRefused extends RuntimeException {
    private final OrderError error;

    OrderRefused(OrderError error) {
      super(error.toString());
      this.error = error;
    }

    OrderError error() {
      return error;
    }
  }

  // ANCHOR_END: expose

  static BigDecimal goods(Order order) {
    return order.lines().stream()
        .map(line -> line.price().multiply(BigDecimal.valueOf(line.quantity())))
        .reduce(BigDecimal.ZERO, BigDecimal::add);
  }

  static Order order(UUID id, OrderStatus status) {
    return new Order(
        id,
        new Customer("Ada", new EmailAddress("ada@example.com")),
        List.of(new LineItem("LAMP", 2, new BigDecimal("40.00"))),
        Instant.parse("2026-10-01T09:00:00Z"),
        Currency.getInstance("GBP"),
        status);
  }

  static JpaOrders orders() {
    return InMemoryJpaOrders.of(
        order(PLACED, OrderStatus.NEW), order(SHIPPED, OrderStatus.SHIPPED));
  }

  public static void main(String[] args) {
    JpaOrders orders = orders();
    Consumer<String> warn = warning -> System.out.println("warning: " + warning);

    // ANCHOR: nested_outcomes
    CheckoutForm form =
        new CheckoutForm(
            new BuyerForm("Ada", "ada.example.com"), new AddressForm("1 High Street", "York", ""));

    Validated<NonEmptyList<FieldError>, Checkout> refused = checkout(form).run();
    // Invalid(NonEmptyList[buyer.email: is not an email address, deliverTo.postcode: is required])
    // ANCHOR_END: nested_outcomes
    System.out.println(refused);

    // ANCHOR: boundary_outcomes
    Either<OrderError, Order> missing = findChangeable(orders, UNKNOWN).run();
    // Left(NotFound[orderId=00000000-0000-0000-0000-000000000009])
    Either<OrderError, Order> shipped = findChangeable(orders, SHIPPED).run();
    // Left(AlreadyShipped[orderId=00000000-0000-0000-0000-000000000002])
    // ANCHOR_END: boundary_outcomes
    System.out.println(missing);
    System.out.println(shipped);

    // ANCHOR: fallback_outcomes
    Try<BigDecimal> fixed = rate(StubRates.down(), StubRates.down(), warn).run();
    // Success(1.15)
    // ANCHOR_END: fallback_outcomes
    System.out.println(fixed);

    // ANCHOR: enrich_outcomes
    Either<StepFailed, PaymentReceipt> declined =
        pay(orders, StubGateway.declining("card_expired"), PLACED).run();
    String step = declined.getLeft().step();
    OrderError cause = declined.getLeft().cause();
    // PaymentDeclined[orderId=00000000-0000-0000-0000-000000000001, code=card_expired]
    // ANCHOR_END: enrich_outcomes
    System.out.println(step);
    System.out.println(cause);

    System.out.println(payFlattened(orders, StubGateway.accepting(), UNKNOWN).run());
    System.out.println(orDefault(find(orders, UNKNOWN).map(o -> 0), 1, "count", warn).run());
    System.out.println(findOptional(orders, UNKNOWN));
    System.out.println(getChangeable(orders, PLACED).id());
  }
}
