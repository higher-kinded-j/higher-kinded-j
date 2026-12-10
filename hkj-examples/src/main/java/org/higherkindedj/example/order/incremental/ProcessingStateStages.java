// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.example.order.incremental;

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

/**
 * The stages a {@link ProcessingState} is built through, one record per stage.
 *
 * <p>Written by hand here, in the shape an annotation processor would generate from the record: its
 * first three components make the starting stage, and each later component adds a stage named after
 * it. A stage holds exactly the values present so far, so none of them is ever null, and its one
 * {@code with} method takes the next value and returns the next stage. The last returns the {@link
 * ProcessingState} itself.
 */
public final class ProcessingStateStages {

  private ProcessingStateStages() {}

  /** Starts with the three values the gather phase produced. */
  public static Start start(
      ValidatedShippingAddress address, Customer customer, ValidatedOrder order) {
    return new Start(address, customer, order);
  }

  /**
   * Any stage, for code that runs at more than one of them.
   *
   * <p>The values every stage has are read directly. A later value is read as an {@link Optional},
   * empty at the stages before its step.
   */
  public sealed interface Stage {

    ValidatedShippingAddress address();

    Customer customer();

    ValidatedOrder order();

    default Optional<InventoryReservation> reservationIfPresent() {
      return Optional.empty();
    }

    default Optional<DiscountResult> discountIfPresent() {
      return Optional.empty();
    }

    default Optional<PaymentConfirmation> paymentIfPresent() {
      return Optional.empty();
    }

    default Optional<ShipmentInfo> shipmentIfPresent() {
      return Optional.empty();
    }
  }

  /** The gather phase is done; no enrich step has run. */
  public record Start(ValidatedShippingAddress address, Customer customer, ValidatedOrder order)
      implements Stage {

    public WithReservation withReservation(InventoryReservation reservation) {
      return new WithReservation(address, customer, order, reservation);
    }
  }

  /** The reservation step has run. */
  public record WithReservation(
      ValidatedShippingAddress address,
      Customer customer,
      ValidatedOrder order,
      InventoryReservation reservation)
      implements Stage {

    public WithDiscount withDiscount(DiscountResult discount) {
      return new WithDiscount(address, customer, order, reservation, discount);
    }

    @Override
    public Optional<InventoryReservation> reservationIfPresent() {
      return Optional.of(reservation);
    }
  }

  /** The discount step has run. */
  public record WithDiscount(
      ValidatedShippingAddress address,
      Customer customer,
      ValidatedOrder order,
      InventoryReservation reservation,
      DiscountResult discount)
      implements Stage {

    public WithPayment withPayment(PaymentConfirmation payment) {
      return new WithPayment(address, customer, order, reservation, discount, payment);
    }

    @Override
    public Optional<InventoryReservation> reservationIfPresent() {
      return Optional.of(reservation);
    }

    @Override
    public Optional<DiscountResult> discountIfPresent() {
      return Optional.of(discount);
    }
  }

  /** The payment step has run. */
  public record WithPayment(
      ValidatedShippingAddress address,
      Customer customer,
      ValidatedOrder order,
      InventoryReservation reservation,
      DiscountResult discount,
      PaymentConfirmation payment)
      implements Stage {

    public WithShipment withShipment(ShipmentInfo shipment) {
      return new WithShipment(address, customer, order, reservation, discount, payment, shipment);
    }

    @Override
    public Optional<InventoryReservation> reservationIfPresent() {
      return Optional.of(reservation);
    }

    @Override
    public Optional<DiscountResult> discountIfPresent() {
      return Optional.of(discount);
    }

    @Override
    public Optional<PaymentConfirmation> paymentIfPresent() {
      return Optional.of(payment);
    }
  }

  /** The shipment step has run. */
  public record WithShipment(
      ValidatedShippingAddress address,
      Customer customer,
      ValidatedOrder order,
      InventoryReservation reservation,
      DiscountResult discount,
      PaymentConfirmation payment,
      ShipmentInfo shipment)
      implements Stage {

    public ProcessingState withNotification(NotificationResult notification) {
      return new ProcessingState(
          address, customer, order, reservation, discount, payment, shipment, notification);
    }

    @Override
    public Optional<InventoryReservation> reservationIfPresent() {
      return Optional.of(reservation);
    }

    @Override
    public Optional<DiscountResult> discountIfPresent() {
      return Optional.of(discount);
    }

    @Override
    public Optional<PaymentConfirmation> paymentIfPresent() {
      return Optional.of(payment);
    }

    @Override
    public Optional<ShipmentInfo> shipmentIfPresent() {
      return Optional.of(shipment);
    }
  }
}
