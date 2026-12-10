// Copyright (c) 2025 - 2026 Magnus Smith
// Licensed under the MIT License. See LICENSE.md in the project root for license information.
package org.higherkindedj.example.order.incremental;

import org.higherkindedj.example.order.model.OrderResult;
import org.higherkindedj.example.order.workflow.ProcessingState;
import org.higherkindedj.example.order.workflow.ProcessingStateLenses;
import org.higherkindedj.hkt.Kind;
import org.higherkindedj.hkt.Monad;
import org.higherkindedj.hkt.TypeArity;
import org.higherkindedj.hkt.WitnessArity;
import org.higherkindedj.hkt.expression.For;

/**
 * The workflow as {@code OrderWorkflow} writes it: one {@link ProcessingState} whose five later
 * fields are null until a lens sets them.
 *
 * <p>Nothing in the types orders the steps. Swap the payment and discount steps and this still
 * compiles, then fails at run time on a null discount.
 */
public final class LensWorkflow {

  private LensWorkflow() {}

  public static <M extends WitnessArity<TypeArity.Unary>> Kind<M, OrderResult> process(
      Monad<M> monad, OrderSteps<M> steps) {
    return For.from(monad, steps.validateAddress())
        .from(address -> steps.lookupCustomer())
        .from(t -> steps.buildOrder(t._1(), t._2()))
        .toState((address, customer, order) -> ProcessingState.initial(address, customer, order))
        .fromThen(s -> steps.reserveInventory(s.order()), ProcessingStateLenses.reservation())
        .fromThen(
            s -> steps.applyDiscounts(s.order(), s.customer()), ProcessingStateLenses.discount())
        .fromThen(
            s -> steps.processPayment(s.order(), s.discount()), ProcessingStateLenses.payment())
        .fromThen(
            s -> steps.createShipment(s.order(), s.address()), ProcessingStateLenses.shipment())
        .fromThen(
            s -> steps.sendNotifications(s.order(), s.customer(), s.discount()),
            ProcessingStateLenses.notification())
        .yield(LensWorkflow::toOrderResult);
  }

  private static OrderResult toOrderResult(ProcessingState s) {
    return OrderResults.of(s.order(), s.discount(), s.payment(), s.shipment());
  }
}
