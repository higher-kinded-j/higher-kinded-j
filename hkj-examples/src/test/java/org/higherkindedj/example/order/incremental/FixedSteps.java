// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.example.order.incremental;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import org.higherkindedj.example.order.model.Customer;
import org.higherkindedj.example.order.model.DiscountResult;
import org.higherkindedj.example.order.model.InventoryReservation;
import org.higherkindedj.example.order.model.NotificationResult;
import org.higherkindedj.example.order.model.PaymentConfirmation;
import org.higherkindedj.example.order.model.PaymentMethod;
import org.higherkindedj.example.order.model.ShipmentInfo;
import org.higherkindedj.example.order.model.ValidatedOrder;
import org.higherkindedj.example.order.model.ValidatedShippingAddress;
import org.higherkindedj.example.order.model.value.CustomerId;
import org.higherkindedj.example.order.model.value.Money;
import org.higherkindedj.example.order.model.value.OrderId;
import org.higherkindedj.hkt.Kind;
import org.higherkindedj.hkt.Monad;
import org.higherkindedj.hkt.TypeArity;
import org.higherkindedj.hkt.WitnessArity;

/**
 * Order steps that answer with fixed values and record the order they ran in. One named step can be
 * made to fail instead.
 */
final class FixedSteps<M extends WitnessArity<TypeArity.Unary>> implements OrderSteps<M> {

  static final Instant NOW = Instant.parse("2026-01-01T00:00:00Z");
  static final ValidatedShippingAddress ADDRESS =
      new ValidatedShippingAddress(
          "Ada",
          "1 High Street",
          "Leeds",
          "LS1 1AA",
          "GB",
          ValidatedShippingAddress.ShippingZone.DOMESTIC);
  static final Customer CUSTOMER =
      new Customer(
          new CustomerId("C-1"),
          "Ada",
          "ada@example.com",
          "0113",
          Customer.CustomerStatus.ACTIVE,
          Customer.LoyaltyTier.GOLD);
  static final ValidatedOrder ORDER =
      new ValidatedOrder(
          new OrderId("ORD-1"),
          CUSTOMER.id(),
          CUSTOMER,
          List.of(),
          Optional.empty(),
          ADDRESS,
          new PaymentMethod.BankTransfer("12345678", "00-00-00"),
          Money.gbp(new BigDecimal("40.00")),
          NOW);
  static final InventoryReservation RESERVATION = new InventoryReservation("RES-1", List.of(), NOW);
  static final DiscountResult DISCOUNT = DiscountResult.noDiscount(ORDER.subtotal());
  static final PaymentConfirmation PAYMENT =
      new PaymentConfirmation("TX-1", DISCOUNT.finalTotal(), NOW, "AUTH-1");
  static final ShipmentInfo SHIPMENT =
      ShipmentInfo.create("SHIP-1", "TRACK-1", "Post", NOW, Money.ZERO_GBP);
  static final NotificationResult NOTIFICATION = NotificationResult.emailOnly("MSG-1");

  private final Monad<M> monad;
  private final String failingStep;
  private final Function<String, Kind<M, ?>> failure;
  private final List<String> ran = new ArrayList<>();

  /** Steps that all succeed. */
  FixedSteps(Monad<M> monad) {
    this(monad, "", _ -> monad.of(""));
  }

  /** Steps of which {@code failingStep} answers with {@code failure} instead of its value. */
  FixedSteps(Monad<M> monad, String failingStep, Function<String, Kind<M, ?>> failure) {
    this.monad = monad;
    this.failingStep = failingStep;
    this.failure = failure;
  }

  /** The steps that ran, in order. */
  List<String> ran() {
    return List.copyOf(ran);
  }

  @SuppressWarnings("unchecked") // a failure carries no value, so it fits any value type
  private <A> Kind<M, A> step(String name, A value) {
    ran.add(name);
    return name.equals(failingStep) ? (Kind<M, A>) failure.apply(name) : monad.of(value);
  }

  @Override
  public Kind<M, ValidatedShippingAddress> validateAddress() {
    return step("address", ADDRESS);
  }

  @Override
  public Kind<M, Customer> lookupCustomer() {
    return step("customer", CUSTOMER);
  }

  @Override
  public Kind<M, ValidatedOrder> buildOrder(ValidatedShippingAddress address, Customer customer) {
    return step("order", ORDER);
  }

  @Override
  public Kind<M, InventoryReservation> reserveInventory(ValidatedOrder order) {
    return step("reservation", RESERVATION);
  }

  @Override
  public Kind<M, DiscountResult> applyDiscounts(ValidatedOrder order, Customer customer) {
    return step("discount", DISCOUNT);
  }

  @Override
  public Kind<M, PaymentConfirmation> processPayment(
      ValidatedOrder order, DiscountResult discount) {
    return step("payment", PAYMENT);
  }

  @Override
  public Kind<M, ShipmentInfo> createShipment(
      ValidatedOrder order, ValidatedShippingAddress address) {
    return step("shipment", SHIPMENT);
  }

  @Override
  public Kind<M, NotificationResult> sendNotifications(
      ValidatedOrder order, Customer customer, DiscountResult discount) {
    return step("notification", NOTIFICATION);
  }
}
