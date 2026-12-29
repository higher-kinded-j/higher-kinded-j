// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.example.book.effect.cookbook;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.higherkindedj.example.book.effect.cookbook.CookbookBook.FIXED_RATE;
import static org.higherkindedj.example.book.effect.cookbook.CookbookBook.PLACED;
import static org.higherkindedj.example.book.effect.cookbook.CookbookBook.SHIPPED;
import static org.higherkindedj.example.book.effect.cookbook.CookbookBook.UNKNOWN;
import static org.higherkindedj.example.book.effect.cookbook.CookbookBook.checkout;
import static org.higherkindedj.example.book.effect.cookbook.CookbookBook.find;
import static org.higherkindedj.example.book.effect.cookbook.CookbookBook.findChangeable;
import static org.higherkindedj.example.book.effect.cookbook.CookbookBook.findOptional;
import static org.higherkindedj.example.book.effect.cookbook.CookbookBook.getChangeable;
import static org.higherkindedj.example.book.effect.cookbook.CookbookBook.orDefault;
import static org.higherkindedj.example.book.effect.cookbook.CookbookBook.order;
import static org.higherkindedj.example.book.effect.cookbook.CookbookBook.orders;
import static org.higherkindedj.example.book.effect.cookbook.CookbookBook.pay;
import static org.higherkindedj.example.book.effect.cookbook.CookbookBook.payFlattened;
import static org.higherkindedj.example.book.effect.cookbook.CookbookBook.rate;
import static org.higherkindedj.hkt.assertions.EitherAssert.assertThatEither;
import static org.higherkindedj.hkt.assertions.TryAssert.assertThatTry;
import static org.higherkindedj.hkt.assertions.ValidatedAssert.assertThatValidated;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import org.higherkindedj.example.book.effect.JpaOrders;
import org.higherkindedj.example.book.effect.PaymentGateway;
import org.higherkindedj.example.book.effect.PaymentReceipt;
import org.higherkindedj.example.book.effect.Rates;
import org.higherkindedj.example.book.effect.StubCourier;
import org.higherkindedj.example.book.effect.StubGateway;
import org.higherkindedj.example.book.effect.StubRates;
import org.higherkindedj.example.book.effect.cookbook.CookbookBook.AddressForm;
import org.higherkindedj.example.book.effect.cookbook.CookbookBook.BuyerForm;
import org.higherkindedj.example.book.effect.cookbook.CookbookBook.Checkout;
import org.higherkindedj.example.book.effect.cookbook.CookbookBook.CheckoutForm;
import org.higherkindedj.example.book.effect.cookbook.CookbookBook.OrderRefused;
import org.higherkindedj.example.book.effect.cookbook.CookbookBook.StepFailed;
import org.higherkindedj.example.book.foundations.CheckoutError;
import org.higherkindedj.example.book.foundations.OrderError;
import org.higherkindedj.example.book.optics.cast.Address;
import org.higherkindedj.example.book.optics.cast.Customer;
import org.higherkindedj.example.book.optics.cast.EmailAddress;
import org.higherkindedj.example.book.optics.cast.OrderStatus;
import org.higherkindedj.hkt.effect.EitherPath;
import org.higherkindedj.hkt.effect.IOPath;
import org.higherkindedj.hkt.effect.Path;
import org.higherkindedj.hkt.either.Either;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Holds what the Cookbook page says of each recipe, and is the page's own example of testing. */
@DisplayName("Cookbook: each recipe does what the page says")
class CookbookBookTest {

  private final List<String> warnings = new ArrayList<>();

  // ANCHOR: test_outcomes
  @Test
  @DisplayName("an order that can change is found")
  void findsAnOrderThatCanChange() {
    assertThatEither(findChangeable(orders(), PLACED).run())
        .hasRight(order(PLACED, OrderStatus.NEW));
  }

  @Test
  @DisplayName("a missing order and a shipped one are refused, each for its own reason")
  void refusesAMissingOrShippedOrder() {
    assertThatEither(findChangeable(orders(), UNKNOWN).run()).hasLeft(OrderError.notFound(UNKNOWN));
    assertThatEither(findChangeable(orders(), SHIPPED).run())
        .hasLeft(OrderError.alreadyShipped(SHIPPED));
  }

  // ANCHOR_END: test_outcomes

  // ANCHOR: test_stops
  @Test
  @DisplayName("a missing order charges no card")
  void chargesNothingForAMissingOrder() {
    AtomicInteger charges = new AtomicInteger();
    PaymentGateway gateway =
        (order, amount) -> {
          charges.incrementAndGet();
          return Either.right(new PaymentReceipt(order.id(), amount, "ch_1"));
        };

    assertThatEither(pay(orders(), gateway, UNKNOWN).run())
        .hasLeft(new StepFailed("find", UNKNOWN, OrderError.notFound(UNKNOWN)));
    assertThat(charges).hasValue(0);
  }

  // ANCHOR_END: test_stops

  @Test
  @DisplayName("a deferred Path does nothing until it is run")
  void asksTheCourierOnlyWhenRun() {
    // ANCHOR: test_deferred
    AtomicInteger asked = new AtomicInteger();
    IOPath<BigDecimal> quote =
        Path.ioCallable(
            () -> {
              asked.incrementAndGet();
              return StubCourier.down().quote(order(PLACED, OrderStatus.NEW));
            });

    assertThat(asked).hasValue(0); // built, and nothing asked

    assertThatTry(quote.runSafe()).isFailure();
    assertThat(asked).hasValue(1); // run, and its exception held
    // ANCHOR_END: test_deferred
  }

  @Test
  @DisplayName("a nested form reports every fault in every part, each by its path")
  void locatesEveryNestedFault() {
    CheckoutForm bad =
        new CheckoutForm(new BuyerForm("", "ada"), new AddressForm(null, "York", ""));

    // ANCHOR: test_fields
    assertThatValidated(checkout(bad).run())
        .hasFieldErrors(
            "buyer.name: is required",
            "buyer.email: is not an email address",
            "deliverTo.street: is required",
            "deliverTo.postcode: is required");
    // ANCHOR_END: test_fields
  }

  @Test
  @DisplayName("a part the client left out is one fault, and the other part is still checked")
  void reportsAMissingPart() {
    assertThatValidated(checkout(new CheckoutForm(null, new AddressForm("", "York", "Y"))).run())
        .hasFieldErrors("buyer: is required", "deliverTo.street: is required");
    assertThatValidated(checkout(new CheckoutForm(new BuyerForm("Ada", "a@b"), null)).run())
        .hasFieldErrors("deliverTo: is required");
  }

  @Test
  @DisplayName("an optional part may be left out, and is checked when it is there")
  void anOptionalPartMayBeLeftOut() {
    assertThatValidated(CookbookBook.billing(null).run()).hasValue(Optional.empty());
    assertThatValidated(CookbookBook.billing(new AddressForm("", "York", "YO1 7HH")).run())
        .hasFieldErrors("street: is required");
    assertThatValidated(CookbookBook.billing(new AddressForm("1 High St", "York", "Y")).run())
        .hasValue(Optional.of(new Address("1 High St", "York", "Y")));
  }

  @Test
  @DisplayName("a nested form with no fault gives the customer and the address")
  void buildsTheCheckout() {
    CheckoutForm good =
        new CheckoutForm(
            new BuyerForm("Ada", "ada@example.com"),
            new AddressForm("1 High Street", "York", "YO1 7HH"));

    assertThatValidated(checkout(good).run())
        .hasValue(
            new Checkout(
                new Customer("Ada", new EmailAddress("ada@example.com")),
                new Address("1 High Street", "York", "YO1 7HH")));
  }

  @Test
  @DisplayName("a source is asked only when the one before it failed, and each failure is reported")
  void triesEachSourceInTurn() {
    AtomicInteger askedStored = new AtomicInteger();
    Rates stored =
        () -> {
          askedStored.incrementAndGet();
          return new BigDecimal("1.16");
        };

    assertThatTry(rate(StubRates.live(), stored, warnings::add).run())
        .hasValue(new BigDecimal("1.17"));
    assertThat(askedStored).hasValue(0);
    assertThat(warnings).isEmpty();

    assertThatTry(rate(StubRates.down(), stored, warnings::add).run())
        .hasValue(new BigDecimal("1.16"));
    assertThat(warnings).containsExactly("live rate: java.io.IOException: rates unreachable");

    warnings.clear();
    assertThatTry(rate(StubRates.down(), StubRates.down(), warnings::add).run())
        .hasValue(FIXED_RATE);
    assertThat(warnings)
        .containsExactly(
            "live rate: java.io.IOException: rates unreachable",
            "stored rate: java.io.IOException: rates unreachable");
  }

  @Test
  @DisplayName(
      "an enriched error says which step failed, and still holds the error that stopped it")
  void keepsTheCause() {
    JpaOrders orders = orders();
    StubGateway declining = StubGateway.declining("card_expired");

    assertThatEither(pay(orders, StubGateway.accepting(), PLACED).run()).isRight();
    assertThatEither(pay(orders, declining, PLACED).run())
        .hasLeft(
            new StepFailed(
                "charge", PLACED, CheckoutError.paymentDeclined(PLACED, "card_expired")));
  }

  @Test
  @DisplayName("a flattened error reads the same for a refused card and a missing order")
  void aFlattenedErrorCannotBeToldApart() {
    StubGateway declining = StubGateway.declining("card_expired");

    assertThat(payFlattened(orders(), declining, PLACED).run())
        .isEqualTo(payFlattened(orders(), declining, UNKNOWN).run());
  }

  @Test
  @DisplayName("a default is used and reported only on failure")
  void reportsTheDefault() {
    EitherPath<OrderError, String> found = find(orders(), PLACED).map(o -> o.customer().name());
    EitherPath<OrderError, String> missing = find(orders(), UNKNOWN).map(o -> o.customer().name());

    assertThatEither(orDefault(found, "guest", "name", warnings::add).run()).hasRight("Ada");
    assertThat(warnings).isEmpty();
    assertThatEither(orDefault(missing, "guest", "name", warnings::add).run()).hasRight("guest");
    assertThat(warnings)
        .containsExactly("name failed: " + OrderError.notFound(UNKNOWN) + ". Using guest");
  }

  @Test
  @DisplayName("a caller that expects an Optional or an exception gets one")
  void exposesTheUsualJavaForms() {
    assertThat(findOptional(orders(), PLACED)).contains(order(PLACED, OrderStatus.NEW));
    assertThat(findOptional(orders(), UNKNOWN)).isEmpty();
    assertThat(getChangeable(orders(), PLACED)).isEqualTo(order(PLACED, OrderStatus.NEW));
    assertThatExceptionOfType(OrderRefused.class)
        .isThrownBy(() -> getChangeable(orders(), SHIPPED))
        .satisfies(
            thrown -> assertThat(thrown.error()).isEqualTo(OrderError.alreadyShipped(SHIPPED)));
  }
}
