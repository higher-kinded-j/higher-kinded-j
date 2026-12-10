// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.example.order.incremental;

import java.util.Objects;
import java.util.Optional;
import org.higherkindedj.example.order.model.Customer;
import org.higherkindedj.example.order.model.DiscountResult;
import org.higherkindedj.example.order.model.InventoryReservation;
import org.higherkindedj.example.order.model.NotificationResult;
import org.higherkindedj.example.order.model.PaymentConfirmation;
import org.higherkindedj.example.order.model.ShipmentInfo;
import org.higherkindedj.example.order.model.ValidatedOrder;
import org.higherkindedj.example.order.model.ValidatedShippingAddress;
import org.higherkindedj.example.order.workflow.ProcessingState;
import org.jspecify.annotations.Nullable;

/**
 * A processing state whose type parameters record which of its five later values are present.
 *
 * <p>Written by hand here, in the shape an annotation processor would generate from {@link
 * ProcessingState}. Each parameter is {@link Empty} or {@link Filled}; a {@code with} method fills
 * one value and flips its parameter, and the static reader for a value accepts only a state whose
 * parameter for it is {@link Filled}. The values themselves sit in nullable fields that nothing
 * outside this class can reach.
 *
 * @param <R> whether the reservation is present
 * @param <D> whether the discount is present
 * @param <P> whether the payment is present
 * @param <S> whether the shipment is present
 * @param <N> whether the notification is present
 */
public final class PhasedState<
    R extends PhasedState.Slot,
    D extends PhasedState.Slot,
    P extends PhasedState.Slot,
    S extends PhasedState.Slot,
    N extends PhasedState.Slot> {

  /** Whether a value is present. Never instantiated. */
  public sealed interface Slot permits Empty, Filled {}

  /** The value is not present yet. */
  public non-sealed interface Empty extends Slot {}

  /** The value is present. */
  public non-sealed interface Filled extends Slot {}

  private final ValidatedShippingAddress address;
  private final Customer customer;
  private final ValidatedOrder order;
  private final @Nullable InventoryReservation reservation;
  private final @Nullable DiscountResult discount;
  private final @Nullable PaymentConfirmation payment;
  private final @Nullable ShipmentInfo shipment;
  private final @Nullable NotificationResult notification;

  private PhasedState(
      ValidatedShippingAddress address,
      Customer customer,
      ValidatedOrder order,
      @Nullable InventoryReservation reservation,
      @Nullable DiscountResult discount,
      @Nullable PaymentConfirmation payment,
      @Nullable ShipmentInfo shipment,
      @Nullable NotificationResult notification) {
    this.address = address;
    this.customer = customer;
    this.order = order;
    this.reservation = reservation;
    this.discount = discount;
    this.payment = payment;
    this.shipment = shipment;
    this.notification = notification;
  }

  /** Starts with the three values the gather phase produced. */
  public static PhasedState<Empty, Empty, Empty, Empty, Empty> start(
      ValidatedShippingAddress address, Customer customer, ValidatedOrder order) {
    return new PhasedState<>(address, customer, order, null, null, null, null, null);
  }

  public ValidatedShippingAddress address() {
    return address;
  }

  public Customer customer() {
    return customer;
  }

  public ValidatedOrder order() {
    return order;
  }

  public PhasedState<Filled, D, P, S, N> withReservation(InventoryReservation reservation) {
    Objects.requireNonNull(reservation, "reservation must not be null");
    return new PhasedState<>(
        address, customer, order, reservation, discount, payment, shipment, notification);
  }

  public PhasedState<R, Filled, P, S, N> withDiscount(DiscountResult discount) {
    Objects.requireNonNull(discount, "discount must not be null");
    return new PhasedState<>(
        address, customer, order, reservation, discount, payment, shipment, notification);
  }

  public PhasedState<R, D, Filled, S, N> withPayment(PaymentConfirmation payment) {
    Objects.requireNonNull(payment, "payment must not be null");
    return new PhasedState<>(
        address, customer, order, reservation, discount, payment, shipment, notification);
  }

  public PhasedState<R, D, P, Filled, N> withShipment(ShipmentInfo shipment) {
    Objects.requireNonNull(shipment, "shipment must not be null");
    return new PhasedState<>(
        address, customer, order, reservation, discount, payment, shipment, notification);
  }

  public PhasedState<R, D, P, S, Filled> withNotification(NotificationResult notification) {
    Objects.requireNonNull(notification, "notification must not be null");
    return new PhasedState<>(
        address, customer, order, reservation, discount, payment, shipment, notification);
  }

  /** Reads the reservation of a state that has one. */
  public static InventoryReservation reservation(PhasedState<Filled, ?, ?, ?, ?> state) {
    return Objects.requireNonNull(state.reservation);
  }

  /** Reads the reservation of a state that may not have one yet. */
  public Optional<InventoryReservation> reservationIfPresent() {
    return Optional.ofNullable(reservation);
  }

  /** Reads the discount of a state that has one. */
  public static DiscountResult discount(PhasedState<?, Filled, ?, ?, ?> state) {
    return Objects.requireNonNull(state.discount);
  }

  /** Reads the discount of a state that may not have one yet. */
  public Optional<DiscountResult> discountIfPresent() {
    return Optional.ofNullable(discount);
  }

  /** Reads the payment of a state that has one. */
  public static PaymentConfirmation payment(PhasedState<?, ?, Filled, ?, ?> state) {
    return Objects.requireNonNull(state.payment);
  }

  /** Reads the payment of a state that may not have one yet. */
  public Optional<PaymentConfirmation> paymentIfPresent() {
    return Optional.ofNullable(payment);
  }

  /** Reads the shipment of a state that has one. */
  public static ShipmentInfo shipment(PhasedState<?, ?, ?, Filled, ?> state) {
    return Objects.requireNonNull(state.shipment);
  }

  /** Reads the shipment of a state that may not have one yet. */
  public Optional<ShipmentInfo> shipmentIfPresent() {
    return Optional.ofNullable(shipment);
  }

  /** Reads the notification of a state that has one. */
  public static NotificationResult notification(PhasedState<?, ?, ?, ?, Filled> state) {
    return Objects.requireNonNull(state.notification);
  }

  /** Reads the notification of a state that may not have one yet. */
  public Optional<NotificationResult> notificationIfPresent() {
    return Optional.ofNullable(notification);
  }

  /** Turns a state with every value present into the record. */
  public static ProcessingState complete(PhasedState<Filled, Filled, Filled, Filled, Filled> s) {
    return new ProcessingState(
        s.address,
        s.customer,
        s.order,
        reservation(s),
        discount(s),
        payment(s),
        shipment(s),
        notification(s));
  }
}
