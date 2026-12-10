// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.example.order.incremental;

import org.higherkindedj.example.order.model.Customer;
import org.higherkindedj.example.order.model.DiscountResult;
import org.higherkindedj.example.order.model.InventoryReservation;
import org.higherkindedj.example.order.model.NotificationResult;
import org.higherkindedj.example.order.model.PaymentConfirmation;
import org.higherkindedj.example.order.model.ShipmentInfo;
import org.higherkindedj.example.order.model.ValidatedOrder;
import org.higherkindedj.example.order.model.ValidatedShippingAddress;
import org.higherkindedj.hkt.Kind;
import org.higherkindedj.hkt.TypeArity;
import org.higherkindedj.hkt.WitnessArity;

/**
 * The eight steps of the order workflow, in whatever effect {@code M} they run in.
 *
 * <p>The first three gather the order; the last five enrich it, each needing values that earlier
 * steps produced.
 *
 * @param <M> the witness type of the effect the steps run in
 */
public interface OrderSteps<M extends WitnessArity<TypeArity.Unary>> {

  Kind<M, ValidatedShippingAddress> validateAddress();

  Kind<M, Customer> lookupCustomer();

  Kind<M, ValidatedOrder> buildOrder(ValidatedShippingAddress address, Customer customer);

  Kind<M, InventoryReservation> reserveInventory(ValidatedOrder order);

  Kind<M, DiscountResult> applyDiscounts(ValidatedOrder order, Customer customer);

  Kind<M, PaymentConfirmation> processPayment(ValidatedOrder order, DiscountResult discount);

  Kind<M, ShipmentInfo> createShipment(ValidatedOrder order, ValidatedShippingAddress address);

  Kind<M, NotificationResult> sendNotifications(
      ValidatedOrder order, Customer customer, DiscountResult discount);
}
