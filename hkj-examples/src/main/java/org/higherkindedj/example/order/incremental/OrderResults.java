// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.example.order.incremental;

import org.higherkindedj.example.order.audit.AuditLog;
import org.higherkindedj.example.order.model.DiscountResult;
import org.higherkindedj.example.order.model.OrderResult;
import org.higherkindedj.example.order.model.PaymentConfirmation;
import org.higherkindedj.example.order.model.ShipmentInfo;
import org.higherkindedj.example.order.model.ValidatedOrder;

/** Assembles the workflow's result from the values it needs, however they were accumulated. */
final class OrderResults {

  private OrderResults() {}

  static OrderResult of(
      ValidatedOrder order,
      DiscountResult discount,
      PaymentConfirmation payment,
      ShipmentInfo shipment) {
    var auditLog =
        AuditLog.EMPTY
            .append(AuditLog.of("ORDER_CREATED", "Order " + order.orderId() + " created"))
            .append(AuditLog.of("PAYMENT_PROCESSED", "Transaction " + payment.transactionId()))
            .append(AuditLog.of("SHIPMENT_CREATED", "Tracking " + shipment.trackingNumber()));
    return new OrderResult(
        order.orderId(),
        order.customerId(),
        discount.finalTotal(),
        payment.transactionId(),
        shipment.trackingNumber(),
        shipment.estimatedDelivery(),
        auditLog);
  }
}
